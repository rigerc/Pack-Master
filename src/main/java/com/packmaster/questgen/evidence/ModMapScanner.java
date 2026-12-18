package com.packmaster.questgen.evidence;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads mod IDs and asset namespaces from NeoForge, Fabric and Quilt JARs. */
public final class ModMapScanner {
    private static final Pattern ASSET = Pattern.compile("^assets/([a-z0-9_.-]+)/");
    private static final Pattern MOD_ID = Pattern.compile("^\\s*modId\\s*=\\s*\"([^\"]+)\"", Pattern.MULTILINE);
    private static final Pattern DISPLAY_NAME = Pattern.compile("^\\s*displayName\\s*=\\s*\"([^\"]+)\"", Pattern.MULTILINE);

    private ModMapScanner() {}

    public record ScanError(Path jar, String message) {}
    public record ScanResult(ModMap modMap, List<ScanError> errors) {
        public ScanResult { errors = List.copyOf(errors); }
    }

    public static ScanResult scan(List<Path> jarPaths) {
        List<Path> jars = jarPaths.stream()
                .map(path -> path.toAbsolutePath().normalize())
                .sorted(Comparator.comparing(Path::toString))
                .toList();
        List<JarData> rows = new ArrayList<>();
        List<ScanError> errors = new ArrayList<>();
        for (Path jar : jars) {
            JarData data = scanJar(jar);
            rows.add(data);
            if (data.error != null) errors.add(new ScanError(jar, data.error));
        }

        Set<String> declared = new LinkedHashSet<>();
        rows.forEach(row -> declared.addAll(row.modIds));

        Map<String, String> owner = new LinkedHashMap<>();
        Map<String, String> display = new LinkedHashMap<>();
        Map<String, Set<String>> namespacesByMod = new LinkedHashMap<>();
        Map<String, Set<String>> modIdsByJar = new LinkedHashMap<>();

        for (JarData row : rows) {
            modIdsByJar.put(row.jar.getFileName().toString(), row.modIds);
            if (row.modIds.isEmpty()) continue;
            String primary = row.modIds.iterator().next();
            display.putIfAbsent(primary, row.displayName == null ? primary : row.displayName);
            Set<String> owned = namespacesByMod.computeIfAbsent(primary, ignored -> new LinkedHashSet<>());
            for (String id : row.modIds) {
                owner.put(id, id); // declared IDs always own themselves
                owned.add(id);
            }
            for (String namespace : row.namespaces) {
                owned.add(namespace);
                if (!declared.contains(namespace)) owner.putIfAbsent(namespace, primary);
            }
        }
        return new ScanResult(new ModMap(owner, display, namespacesByMod, modIdsByJar), errors);
    }

    private static JarData scanJar(Path path) {
        JarData result = new JarData(path);
        try (ZipFile zip = new ZipFile(path.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            Set<String> names = new LinkedHashSet<>();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                names.add(name);
                Matcher asset = ASSET.matcher(name);
                if (asset.find()) result.namespaces.add(asset.group(1));
            }

            String metadata = null;
            for (String candidate : List.of("META-INF/mods.toml", "META-INF/neoforge.mods.toml")) {
                if (names.contains(candidate)) {
                    metadata = readText(zip, zip.getEntry(candidate));
                    Matcher ids = MOD_ID.matcher(metadata);
                    while (ids.find()) result.modIds.add(ids.group(1));
                    Matcher display = DISPLAY_NAME.matcher(metadata);
                    if (display.find()) result.displayName = display.group(1);
                    break;
                }
            }

            if (result.modIds.isEmpty()) {
                String fabric = names.contains("fabric.mod.json") ? "fabric.mod.json"
                        : names.contains("quilt.mod.json") ? "quilt.mod.json" : null;
                if (fabric != null) {
                    JsonElement parsed = JsonParser.parseString(readText(zip, zip.getEntry(fabric)));
                    if (parsed.isJsonObject()) {
                        JsonObject root = parsed.getAsJsonObject();
                        JsonObject quilt = root.has("quilt_loader") && root.get("quilt_loader").isJsonObject()
                                ? root.getAsJsonObject("quilt_loader") : null;
                        String id = string(quilt == null ? null : quilt.get("id"));
                        if (id == null) id = string(root.get("id"));
                        if (id != null) result.modIds.add(id);
                        JsonObject quiltMetadata = quilt != null && quilt.has("metadata")
                                && quilt.get("metadata").isJsonObject() ? quilt.getAsJsonObject("metadata") : null;
                        result.displayName = string(quiltMetadata == null ? null : quiltMetadata.get("name"));
                        if (result.displayName == null) result.displayName = string(root.get("name"));
                    }
                }
            }
        } catch (Exception exception) {
            result.error = exception.getClass().getSimpleName() + ": " + exception.getMessage();
        }
        return result;
    }

    private static String readText(ZipFile zip, ZipEntry entry) throws IOException {
        if (entry == null) throw new IOException("Missing metadata entry");
        if (entry.getSize() > 1024 * 1024) throw new IOException("Metadata entry exceeds 1 MiB");
        try (InputStream input = zip.getInputStream(entry);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            int total = 0;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > 1024 * 1024) throw new IOException("Metadata entry exceeds 1 MiB");
                output.write(buffer, 0, read);
            }
            return output.toString(StandardCharsets.UTF_8);
        }
    }

    private static String string(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static final class JarData {
        private final Path jar;
        private final Set<String> modIds = new LinkedHashSet<>();
        private final Set<String> namespaces = new LinkedHashSet<>();
        private String displayName;
        private String error;
        private JarData(Path jar) { this.jar = jar; }
    }
}
