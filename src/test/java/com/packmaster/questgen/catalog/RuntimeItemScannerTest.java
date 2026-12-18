package com.packmaster.questgen.catalog;

import static org.junit.jupiter.api.Assertions.*;

import com.packmaster.questgen.config.PackContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RuntimeItemScannerTest {
    @TempDir Path temp;

    @Test
    void scansRecursiveStartupScriptsAndNormalizesImplicitNamespace() throws IOException {
        Path game = Files.createDirectories(temp.resolve("pack"));
        Files.createDirectories(game.resolve("mods"));
        Path scripts = Files.createDirectories(game.resolve("kubejs/startup_scripts/nested"));
        Files.writeString(scripts.resolve("items.js"), """
                StartupEvents.registry('item', event => {
                    event.create('copper_widget')
                    event.create("custom:reinforced_widget")
                    event.create('decor/mini_lamp')
                })
                """);
        PackContext context = PackContext.discover(game, temp.resolve("state"));

        RuntimeItemScanner.ScanResult result = RuntimeItemScanner.scan(context, true,
                Set.of("manual:extra_item"));

        assertEquals(Set.of("manual:extra_item", "kubejs:copper_widget",
                "custom:reinforced_widget", "kubejs:decor/mini_lamp"), result.itemIds());
        assertTrue(result.errors().isEmpty());
    }

    @Test
    void canDisableScriptScanningWhileKeepingExplicitExtraItems() throws IOException {
        Path game = Files.createDirectories(temp.resolve("pack"));
        Files.createDirectories(game.resolve("mods"));
        PackContext context = PackContext.discover(game, temp.resolve("state"));
        assertEquals(Set.of("manual:extra"), RuntimeItemScanner.scan(context, false,
                Set.of("manual:extra")).itemIds());
    }
}
