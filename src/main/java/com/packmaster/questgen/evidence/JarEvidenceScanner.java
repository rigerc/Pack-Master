package com.packmaster.questgen.evidence;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.packmaster.questgen.config.PackContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Bounded, deterministic scanner for the resource evidence QuestGen2 uses to
 * distinguish real items from tooltip-shaped language keys.
 */
public final class JarEvidenceScanner {
    private static final long MAX_JSON_BYTES = 8L * 1024 * 1024;
    private static final Pattern MODEL = Pattern.compile(
            "^assets/([a-z0-9_.-]+)/models/item/([a-z0-9_./-]+)\\.json$");
    private static final Pattern STATE = Pattern.compile(
            "^assets/([a-z0-9_.-]+)/blockstates/([a-z0-9_./-]+)\\.json$");
    private static final Pattern LANG = Pattern.compile(
            "^assets/([a-z0-9_.-]+)/lang/en_us\\.json$");
    private static final Pattern RECIPE = Pattern.compile(
            "^data/([a-z0-9_.-]+)/recipes?/.*\\.json$");
    private static final Pattern ITEM_TAG = Pattern.compile(
            "^data/([a-z0-9_.-]+)/tags/items?/.*\\.json$");
    private static final Pattern LOOT = Pattern.compile(
            "^data/([a-z0-9_.-]+)/loot_tables?/.*\\.json$");
    private static final Pattern ADVANCEMENT = Pattern.compile(
            "^data/([a-z0-9_.-]+)/advancements?/.*\\.json$");
    private static final Pattern LANG_KEY = Pattern.compile(
            "^(?:item|block)\\.([a-z0-9_-]+)\\.([a-z0-9_/.-]+)$");
    private static final Pattern RESOURCE_ID = Pattern.compile(
            "^[a-z0-9_.-]+:[a-z0-9_./-]+$");

    private JarEvidenceScanner() {}

    public record ScanError(Path jar, String message) {}
    public record ScanResult(EvidenceIndex evidence, List<ScanError> errors, int jarsScanned) {
        public ScanResult {
            errors = List.copyOf(errors);
        }
    }

    public static ScanResult scan(List<Path> jarPaths, int parallelism) {
        if (parallelism < 1) throw new IllegalArgumentException("parallelism must be positive");
        List<Path> jars = jarPaths.stream()
                .map(path -> path.toAbsolutePath().normalize())
                .sorted(Comparator.comparing(Path::toString))
                .toList();

        List<JarResult> results = new ArrayList<>(jars.size());
        ExecutorService executor = Executors.newFixedThreadPool(Math.min(parallelism, Math.max(1, jars.size())));
        try {
            List<Callable<JarResult>> tasks = jars.stream()
                    .<Callable<JarResult>>map(path -> () -> scanJar(path))
                    .toList();
            for (var future : executor.invokeAll(tasks)) {
                try {
                    results.add(future.get());
                } catch (ExecutionException exception) {
                    results.add(JarResult.failure(jars.get(results.size()), rootMessage(exception)));
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("JAR scan interrupted", exception);
        } finally {
            executor.shutdownNow();
        }

        Set<String> model = new LinkedHashSet<>();
        Set<String> state = new LinkedHashSet<>();
        Set<String> result = new LinkedHashSet<>();
        Set<String> ingredient = new LinkedHashSet<>();
        Set<String> tagged = new LinkedHashSet<>();
        Set<String> loot = new LinkedHashSet<>();
        Set<String> advance = new LinkedHashSet<>();
        Map<String, String> lang = new LinkedHashMap<>();
        List<ScanError> errors = new ArrayList<>();

        for (JarResult jar : results) {
            model.addAll(jar.model);
            state.addAll(jar.state);
            result.addAll(jar.result);
            ingredient.addAll(jar.ingredient);
            tagged.addAll(jar.tagged);
            loot.addAll(jar.loot);
            advance.addAll(jar.advance);
            jar.lang.forEach(lang::putIfAbsent);
            if (jar.error != null) errors.add(new ScanError(jar.path, jar.error));
        }
        tagged.removeIf(id -> id.startsWith("#"));
        return new ScanResult(new EvidenceIndex(model, state, result, ingredient,
                tagged, loot, advance, lang), errors, jars.size());
    }

    /** Scans every mod JAR plus the explicitly resolved vanilla client JAR. */
    public static ScanResult scanPack(PackContext pack, int parallelism) throws IOException {
        List<Path> jars;
        try (var files = Files.list(pack.modsDirectory())) {
            jars = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        }
        Path vanilla = pack.vanillaJar();
        if (vanilla != null && Files.isRegularFile(vanilla)) {
            List<Path> withVanilla = new ArrayList<>(jars);
            withVanilla.add(vanilla);
            jars = List.copyOf(withVanilla);
        }
        return scan(jars, parallelism);
    }

    private static JarResult scanJar(Path path) {
        JarResult result = new JarResult(path);
        try (ZipFile zip = new ZipFile(path.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();

                Matcher matcher = MODEL.matcher(name);
                if (matcher.matches()) {
                    result.model.add(matcher.group(1) + ":" + matcher.group(2));
                    continue;
                }
                matcher = STATE.matcher(name);
                if (matcher.matches()) {
                    result.state.add(matcher.group(1) + ":" + matcher.group(2));
                    continue;
                }

                if (LANG.matcher(name).matches()) {
                    JsonElement json = readJson(zip, entry);
                    if (json != null && json.isJsonObject()) readLanguage(json.getAsJsonObject(), result.lang);
                    continue;
                }

                if (RECIPE.matcher(name).matches()) {
                    JsonElement json = readJson(zip, entry);
                    if (json != null) {
                        collectRecipeResults(json, result.result);
                        walkIds(json, Set.of("item", "items"), result.ingredient);
                    }
                } else if (ITEM_TAG.matcher(name).matches()) {
                    JsonElement json = readJson(zip, entry);
                    if (json != null) walkIds(json, Set.of("values", "id"), result.tagged);
                } else if (LOOT.matcher(name).matches()) {
                    JsonElement json = readJson(zip, entry);
                    if (json != null) walkIds(json, Set.of("name"), result.loot);
                } else if (ADVANCEMENT.matcher(name).matches()) {
                    JsonElement json = readJson(zip, entry);
                    if (json != null) walkIds(json, Set.of("item", "items"), result.advance);
                }
            }
        } catch (Exception exception) {
            result.error = rootMessage(exception);
        }
        return result;
    }

    private static JsonElement readJson(ZipFile zip, ZipEntry entry) throws IOException {
        if (entry.getSize() > MAX_JSON_BYTES) return null;
        try (InputStream input = zip.getInputStream(entry);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            long total = 0;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_JSON_BYTES) return null;
                output.write(buffer, 0, read);
            }
            return JsonParser.parseString(output.toString(StandardCharsets.UTF_8));
        } catch (RuntimeException malformedJson) {
            return null;
        }
    }

    private static void readLanguage(JsonObject object, Map<String, String> output) {
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            Matcher key = LANG_KEY.matcher(entry.getKey());
            if (!key.matches() || !entry.getValue().isJsonPrimitive()
                    || !entry.getValue().getAsJsonPrimitive().isString()) continue;
            String value = entry.getValue().getAsString();
            if (!value.isEmpty()) output.putIfAbsent(key.group(1) + ":" + key.group(2), value);
        }
    }

    private static void collectRecipeResults(JsonElement root, Set<String> output) {
        walk(root, (key, value) -> {
            if (!key.equals("result") && !key.equals("output")) return;
            addResourceId(value, output);
            if (value.isJsonObject()) {
                JsonObject object = value.getAsJsonObject();
                addResourceId(object.get("item"), output);
                addResourceId(object.get("id"), output);
            }
        });
    }

    private static void walkIds(JsonElement root, Set<String> keys, Set<String> output) {
        walk(root, (key, value) -> {
            if (!keys.contains(key)) return;
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                addResourceId(value, output);
            } else if (value.isJsonArray()) {
                for (JsonElement element : value.getAsJsonArray()) {
                    if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                        addResourceId(element, output);
                    } else {
                        walk(element, (nestedKey, nested) -> {
                            if (keys.contains(nestedKey)) addResourceId(nested, output);
                        });
                    }
                }
            }
        });
    }

    private static void walk(JsonElement root, JsonVisitor visitor) {
        if (root == null || root.isJsonNull()) return;
        if (root.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
                visitor.visit(entry.getKey(), entry.getValue());
                walk(entry.getValue(), visitor);
            }
        } else if (root.isJsonArray()) {
            for (JsonElement element : root.getAsJsonArray()) walk(element, visitor);
        }
    }

    private static void addResourceId(JsonElement value, Set<String> output) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String id = value.getAsString();
            if (RESOURCE_ID.matcher(id).matches()) output.add(id);
        }
    }

    private static String rootMessage(Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null) cause = cause.getCause();
        String message = cause.getMessage();
        return cause.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    @FunctionalInterface
    private interface JsonVisitor {
        void visit(String key, JsonElement value);
    }

    private static final class JarResult {
        private final Path path;
        private final Set<String> model = new LinkedHashSet<>();
        private final Set<String> state = new LinkedHashSet<>();
        private final Set<String> result = new LinkedHashSet<>();
        private final Set<String> ingredient = new LinkedHashSet<>();
        private final Set<String> tagged = new LinkedHashSet<>();
        private final Set<String> loot = new LinkedHashSet<>();
        private final Set<String> advance = new LinkedHashSet<>();
        private final Map<String, String> lang = new LinkedHashMap<>();
        private String error;

        private JarResult(Path path) { this.path = path; }
        private static JarResult failure(Path path, String message) {
            JarResult result = new JarResult(path);
            result.error = message;
            return result;
        }
    }
}
