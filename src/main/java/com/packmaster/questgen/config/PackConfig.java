package com.packmaster.questgen.config;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Per-pack QuestGen2 tuning and relative directory settings.
 *
 * <p>JSON persistence is deliberately kept outside this pure domain record;
 * callers can adapt the existing Pack Master configuration/data layer.</p>
 */
public record PackConfig(
        String modsDir,
        String questsDir,
        String kubejsDir,
        String vanillaJar,
        int targetMin,
        int targetMax,
        int row,
        int pageRows,
        double colStep,
        double rowStep,
        int bigModItems,
        int chapterTarget,
        int minChapter) {

    public PackConfig {
        requireRelative(modsDir, "modsDir");
        requireRelative(questsDir, "questsDir");
        requireRelative(kubejsDir, "kubejsDir");
        if (vanillaJar != null && !Path.of(vanillaJar).isAbsolute()) {
            // A relative vanilla jar is interpreted relative to the game root.
            requireRelative(vanillaJar, "vanillaJar");
        }
        if (targetMin < 1 || targetMax < targetMin) {
            throw new IllegalArgumentException("Require 1 <= targetMin <= targetMax");
        }
        if (row < 1 || pageRows < 1 || bigModItems < 1 || chapterTarget < 1 || minChapter < 1) {
            throw new IllegalArgumentException("Pack sizing values must be positive");
        }
        if (!Double.isFinite(colStep) || colStep <= 0
                || !Double.isFinite(rowStep) || rowStep <= 0) {
            throw new IllegalArgumentException("Quest layout steps must be finite and positive");
        }
    }

    public static PackConfig defaults() {
        return new PackConfig(
                "mods",
                "config/ftbquests/quests",
                "kubejs",
                null,
                42,
                50,
                6,
                7,
                2.0,
                2.0,
                40,
                46,
                20);
    }

    private static void requireRelative(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || Path.of(value).isAbsolute()) {
            throw new IllegalArgumentException(name + " must be a non-empty relative path");
        }
        Path normalized = Path.of(value).normalize();
        if (normalized.startsWith("..")) {
            throw new IllegalArgumentException(name + " must not escape the pack root");
        }
    }
}
