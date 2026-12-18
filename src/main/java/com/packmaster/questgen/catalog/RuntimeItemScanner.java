package com.packmaster.questgen.catalog;

import com.packmaster.questgen.config.PackContext;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds KubeJS startup-script item registrations that cannot appear in mod JARs. */
public final class RuntimeItemScanner {
    private static final long MAX_SCRIPT_BYTES = 4L * 1024 * 1024;
    private static final Pattern CREATE = Pattern.compile(
            "\\\\.create\\\\(\\\\s*['\\\"]([a-z0-9_.:-]+(?:/[a-z0-9_.-]+)*)['\\\"]");

    private RuntimeItemScanner() {}

    public record ScanError(Path script, String message) {}
    public record ScanResult(Set<String> itemIds, List<ScanError> errors) {
        public ScanResult {
            itemIds = Set.copyOf(itemIds);
            errors = List.copyOf(errors);
        }
    }

    public static ScanResult scan(PackContext pack, boolean enabled, Set<String> extraItems) throws IOException {
        Set<String> result = new LinkedHashSet<>(extraItems);
        if (!enabled) return new ScanResult(result, List.of());

        Path scripts = pack.kubejsDirectory().resolve("startup_scripts");
        if (!Files.isDirectory(scripts)) return new ScanResult(result, List.of());

        List<ScanError> errors = new ArrayList<>();
        try (var files = Files.walk(scripts)) {
            List<Path> paths = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".js"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
            for (Path path : paths) {
                try {
                    if (Files.size(path) > MAX_SCRIPT_BYTES) {
                        errors.add(new ScanError(path, "Script exceeds 4 MiB limit"));
                        continue;
                    }
                    String source = Files.readString(path, StandardCharsets.UTF_8);
                    Matcher matcher = CREATE.matcher(source);
                    while (matcher.find()) {
                        String id = matcher.group(1);
                        result.add(id.indexOf(':') >= 0 ? id : "kubejs:" + id);
                    }
                } catch (IOException exception) {
                    errors.add(new ScanError(path, exception.getClass().getSimpleName()
                            + ": " + exception.getMessage()));
                }
            }
        }
        return new ScanResult(result, errors);
    }
}
