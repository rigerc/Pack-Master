package com.packmaster.questgen.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Resolved filesystem context for one modpack.
 *
 * <p>Game paths and persistent QuestGen state are kept separate. Every
 * configured game-relative path is normalized and checked to remain beneath
 * the selected game root.</p>
 */
public record PackContext(Path gameRoot, Path stateRoot, String slug, PackConfig config) {
    public PackContext {
        gameRoot = Objects.requireNonNull(gameRoot, "gameRoot").toAbsolutePath().normalize();
        stateRoot = Objects.requireNonNull(stateRoot, "stateRoot").toAbsolutePath().normalize();
        slug = Objects.requireNonNull(slug, "slug");
        config = Objects.requireNonNull(config, "config");
        if (slug.isBlank() || slug.contains("/") || slug.contains("\\") || slug.equals(".") || slug.equals("..")) {
            throw new IllegalArgumentException("Pack slug must be a single safe path segment");
        }
    }

    public static PackContext discover(Path candidate, Path stateDirectory) throws IOException {
        return discover(candidate, stateDirectory, PackConfig.defaults());
    }

    public static PackContext discover(Path candidate, Path stateDirectory, PackConfig config) throws IOException {
        Objects.requireNonNull(candidate, "candidate");
        Path input = candidate.toAbsolutePath().normalize();
        for (Path possible : List.of(
                input,
                input.resolve(".minecraft"),
                input.resolve("minecraft"))) {
            if (Files.isDirectory(possible.resolve(config.modsDir()))) {
                Path root = possible.toRealPath();
                return new PackContext(root, stateDirectory, slugify(root), config);
            }
        }
        throw new IOException("No modpack root found at " + input + " (expected " + config.modsDir() + "/)");
    }

    public Path modsDirectory() { return gamePath(config.modsDir()); }
    public Path questsDirectory() { return gamePath(config.questsDir()); }
    public Path chaptersDirectory() { return questsDirectory().resolve("chapters"); }
    public Path chapterGroupsFile() { return questsDirectory().resolve("chapter_groups.snbt"); }
    public Path questDataFile() { return questsDirectory().resolve("data.snbt"); }
    public Path kubejsDirectory() { return gamePath(config.kubejsDir()); }
    public Path pristineChaptersDirectory() { return statePath("chapters_pristine"); }
    public Path evidenceIndexFile() { return statePath("evidence.json"); }
    public Path modMapFile() { return statePath("modmap.json"); }

    public Path gamePath(String relative) {
        return resolveInside(gameRoot, relative, "game path");
    }

    public Path statePath(String relative) {
        return resolveInside(stateRoot, relative, "state path");
    }

    public Path vanillaJar() {
        if (config.vanillaJar() == null) return null;
        Path configured = Path.of(config.vanillaJar());
        return configured.isAbsolute() ? configured.normalize() : gamePath(config.vanillaJar());
    }

    /** Prefer persisted state, then the locations used by QuestGen2's KubeJS dump. */
    public Path findDump(String fileName) {
        List<Path> candidates = List.of(
                statePath(fileName),
                kubejsDirectory().resolve("exported").resolve(fileName),
                kubejsDirectory().resolve(fileName),
                gamePath("exported/" + fileName));
        return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
    }

    private static Path resolveInside(Path root, String relative, String description) {
        Path supplied = Path.of(Objects.requireNonNull(relative, "relative"));
        if (supplied.isAbsolute()) {
            throw new IllegalArgumentException(description + " must be relative: " + relative);
        }
        Path resolved = root.resolve(supplied).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException(description + " escapes its root: " + relative);
        }
        return resolved;
    }

    public static String slugify(Path root) {
        String name = root.getFileName() == null ? "pack" : root.getFileName().toString();
        if (name.equalsIgnoreCase(".minecraft") || name.equalsIgnoreCase("minecraft")) {
            Path parent = root.getParent();
            if (parent != null && parent.getFileName() != null) name = parent.getFileName().toString();
        }
        String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug.isEmpty() ? "pack" : slug;
    }
}
