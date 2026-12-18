package com.packmaster.questgen.evidence;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModMapScannerTest {
    @TempDir Path temp;

    @Test
    void declaredModIdsOwnTheirNamespacesBeforeAssetOnlyAddons() throws IOException {
        Path addon = temp.resolve("a-addon.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(addon))) {
            entry(zip, "assets/examplemod_addon/models/item/addon.json", "{}");
            entry(zip, "assets/examplemod/models/item/shared.json", "{}");
            entry(zip, "META-INF/mods.toml", """
                    [[mods]]
                    modId="addon"
                    displayName="Addon"
                    """);
        }
        Path base = temp.resolve("z-base.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(base))) {
            entry(zip, "assets/examplemod/models/item/base.json", "{}");
            entry(zip, "META-INF/neoforge.mods.toml", """
                    [[mods]]
                    modId="examplemod"
                    displayName="Example Mod"
                    """);
        }

        ModMap map = ModMapScanner.scan(List.of(addon, base)).modMap();

        assertEquals("addon", map.ownerOf("addon"));
        assertEquals("examplemod", map.ownerOf("examplemod"));
        assertEquals("addon", map.ownerOf("examplemod_addon"));
        assertEquals("Addon", map.display().get("addon"));
        assertTrue(map.namespacesByMod().get("addon").contains("examplemod_addon"));
    }

    @Test
    void readsFabricModMetadata() throws IOException {
        Path jar = temp.resolve("fabric.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            entry(zip, "assets/fabricexample/models/item/item.json", "{}");
            entry(zip, "fabric.mod.json", "{\"id\":\"fabricexample\",\"name\":\"Fabric Example\"}");
        }
        ModMap map = ModMapScanner.scan(List.of(jar)).modMap();
        assertEquals("fabricexample", map.ownerOf("fabricexample"));
        assertEquals("Fabric Example", map.display().get("fabricexample"));
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
