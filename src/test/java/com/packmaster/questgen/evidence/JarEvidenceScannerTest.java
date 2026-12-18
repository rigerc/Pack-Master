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

class JarEvidenceScannerTest {
    @TempDir Path temp;

    @Test
    void separatesHoldableEvidenceFromBlockstateAndLanguageOnlyIds() throws IOException {
        Path jar = temp.resolve("fixture.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            entry(zip, "assets/example/models/item/copper_ingot.json", "{}");
            entry(zip, "assets/example/blockstates/copper_block.json", "{}");
            entry(zip, "assets/example/lang/en_us.json",
                    """
                    {
                      "item.example.copper_ingot": "Copper Ingot",
                      "item.example.copper_ingot.tooltip": "A useful item",
                      "item.example.ghost_item": "Ghost Item"
                    }
                    """);
            entry(zip, "data/example/recipes/copper.json",
                    """
                    {"type":"minecraft:crafting_shaped",
                     "key":{"C":{"item":"example:copper_ore"}},
                     "result":{"item":"example:copper_ingot"}}
                    """);
            entry(zip, "data/example/tags/items/ingots.json",
                    "{\"values\":[\"example:copper_ingot\",\"#forge:ingots\"]}");
            entry(zip, "data/example/loot_tables/blocks/copper_ore.json",
                    "{\"pools\":[{\"entries\":[{\"type\":\"minecraft:item\",\"name\":\"example:copper_ore\"}]}]}");
            entry(zip, "data/example/advancements/root.json",
                    "{\"criteria\":{\"has_item\":{\"trigger\":\"minecraft:inventory_changed\",\"conditions\":{\"items\":[{\"items\":[\"example:copper_ingot\"]}]}}}}");
        }

        JarEvidenceScanner.ScanResult scan = JarEvidenceScanner.scan(List.of(jar), 2);
        EvidenceIndex evidence = scan.evidence();

        assertTrue(evidence.model().contains("example:copper_ingot"));
        assertTrue(evidence.state().contains("example:copper_block"));
        assertTrue(evidence.hasHoldableEvidence("example:copper_ingot"));
        assertTrue(evidence.ingredient().contains("example:copper_ore"));
        assertTrue(evidence.tagged().contains("example:copper_ingot"));
        assertTrue(evidence.loot().contains("example:copper_ore"));
        assertFalse(evidence.hasHoldableEvidence("example:copper_block"));
        assertFalse(evidence.hasHoldableEvidence("example:ghost_item"));
        assertFalse(evidence.tagged().contains("#forge:ingots"));
        assertEquals("Copper Ingot", evidence.lang().get("example:copper_ingot"));
        assertFalse(evidence.lang().containsKey("example:copper_ingot.tooltip"));
        assertTrue(scan.errors().isEmpty());
    }

    @Test
    void reportsUnreadableJarsWithoutDiscardingOtherResults() throws IOException {
        Path valid = temp.resolve("valid.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(valid))) {
            entry(zip, "assets/example/models/item/valid.json", "{}");
        }
        Path invalid = Files.writeString(temp.resolve("broken.jar"), "not a zip", StandardCharsets.UTF_8);

        JarEvidenceScanner.ScanResult scan = JarEvidenceScanner.scan(List.of(invalid, valid), 2);

        assertTrue(scan.evidence().model().contains("example:valid"));
        assertEquals(1, scan.errors().size());
        assertEquals(2, scan.jarsScanned());
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
