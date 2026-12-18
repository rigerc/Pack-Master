package com.packmaster.questgen.config;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackContextTest {
    @TempDir Path temp;

    @Test
    void discoversGameRootAndPrismMinecraftSubdirectory() throws IOException {
        Path instance = Files.createDirectories(temp.resolve("My Pack"));
        Path game = Files.createDirectories(instance.resolve(".minecraft"));
        Files.createDirectories(game.resolve("mods"));

        PackContext context = PackContext.discover(instance, temp.resolve("state"));

        assertEquals(game.toRealPath(), context.gameRoot());
        assertEquals("my-pack", context.slug());
        assertEquals(game.resolve("mods"), context.modsDirectory());
        assertEquals(temp.resolve("state").toAbsolutePath().normalize(), context.stateRoot());
    }

    @Test
    void resolvesQuestGenPathsAndPrefersPersistedDump() throws IOException {
        Path game = Files.createDirectories(temp.resolve("pack"));
        Files.createDirectories(game.resolve("mods"));
        Path state = Files.createDirectories(temp.resolve("state"));
        Files.createDirectories(state.resolve("registry.json"));
        Path persisted = Files.writeString(state.resolve("items.json"), "[]");

        PackContext context = PackContext.discover(game, state);
        assertEquals(game.resolve("config/ftbquests/quests/chapters"), context.chaptersDirectory());
        assertEquals(persisted, context.findDump("items.json"));
    }

    @Test
    void rejectsPathTraversalAndAbsoluteOverrides() {
        PackContext context = new PackContext(temp, temp.resolve("state"), "pack", PackConfig.defaults());
        assertThrows(IllegalArgumentException.class, () -> context.gamePath("../outside"));
        assertThrows(IllegalArgumentException.class, () -> context.statePath("/tmp/outside"));
        assertThrows(IllegalArgumentException.class, () -> new PackConfig(
                "../mods", "config/ftbquests/quests", "kubejs", null,
                42, 50, 6, 7, 2.0, 2.0, 40, 46, 20));
    }

    @Test
    void rejectsNonPackDirectories() {
        assertThrows(IOException.class, () -> PackContext.discover(temp, temp.resolve("state")));
    }
}
