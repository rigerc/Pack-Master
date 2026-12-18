package com.packmaster.common.io;

import com.packmaster.common.util.HashUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AtomicFileWriterTest {

    @TempDir
    Path tmp;

    @Test
    void writesInsideARunAreHashedByRelativePath() throws Exception {
        Path run = tmp.resolve("run");
        try (AtomicFileWriter.RunScope scope = AtomicFileWriter.openRun(run, false, true)) {
            AtomicFileWriter.write(run.resolve("datasets/items/by_mod/minecraft/stone.json"), "{}");
            AtomicFileWriter.writeDurable(run.resolve("manifest.json"), "{\"ok\":true}");
            AtomicFileWriter.write(run.resolve("checksums.json"), "{}");

            Map<String, String> sums = scope.checksums();
            assertEquals(HashUtil.sha256("{}".getBytes()), sums.get("datasets/items/by_mod/minecraft/stone.json"));
            assertTrue(sums.containsKey("manifest.json"));
            assertFalse(sums.containsKey("checksums.json"), "checksums.json never lists itself");
        }
        assertEquals("{}", Files.readString(run.resolve("datasets/items/by_mod/minecraft/stone.json")));
        assertFalse(Files.exists(run.resolve("datasets/items/by_mod/minecraft/stone.json.tmp")));
    }

    @Test
    void writesOutsideAnOpenRunAreNotRecorded() throws Exception {
        Path run = tmp.resolve("run");
        try (AtomicFileWriter.RunScope scope = AtomicFileWriter.openRun(run, false, true)) {
            AtomicFileWriter.write(tmp.resolve("elsewhere/report.json"), "x");
            assertTrue(scope.checksums().isEmpty());
        }
        assertEquals("x", Files.readString(tmp.resolve("elsewhere/report.json")));
    }

    @Test
    void aClosedRunStopsRecording() throws Exception {
        Path run = tmp.resolve("run");
        AtomicFileWriter.RunScope scope = AtomicFileWriter.openRun(run, false, true);
        scope.close();
        AtomicFileWriter.write(run.resolve("late.json"), "x");
        assertTrue(scope.checksums().isEmpty());
    }

    @Test
    void checksumsCanBeSwitchedOff() throws Exception {
        Path run = tmp.resolve("run");
        try (AtomicFileWriter.RunScope scope = AtomicFileWriter.openRun(run, true, false)) {
            AtomicFileWriter.write(run.resolve("a.json"), "x");
            assertTrue(scope.checksums().isEmpty());
        }
        assertEquals("x", Files.readString(run.resolve("a.json")));
    }
}
