package com.packmaster.common.dump;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RunPrunerTest {

    private static final String PACK = "e3b0c44298fc1c149afbf4c8996fb924";

    @TempDir
    Path tmp;

    private Path run(String id, String manifest) throws IOException {
        Path dir = tmp.resolve(PACK).resolve(id);
        Files.createDirectories(dir.resolve("datasets"));
        Files.writeString(dir.resolve("datasets/data.json"), "x".repeat(100));
        if (manifest != null) Files.writeString(dir.resolve("manifest.json"), manifest);
        return dir;
    }

    private static String complete(String id) {
        return "{\"run_id\":\"" + id + "\",\"timestamp\":\"2026-01-01T00:00:00Z\"}";
    }

    private static String cancelled(String id) {
        return "{\"run_id\":\"" + id + "\",\"cancelled\":true}";
    }

    private List<String> ids(List<Path> dirs) {
        return dirs.stream().map(p -> p.getFileName().toString()).sorted().toList();
    }

    @Test
    void keepsNewestRunsAndDeletesUnfinishedOnes() throws Exception {
        run("20260101_000000", complete("20260101_000000"));
        run("20260102_000000", complete("20260102_000000"));
        run("20260103_000000", complete("20260103_000000"));
        run("20260104_000000", complete("20260104_000000"));
        run("20260105_000000", cancelled("20260105_000000"));
        run("20260106_000000", null);
        Path current = tmp.resolve(PACK).resolve("20260104_000000");
        long expectedBytes = RunPruner.directorySize(tmp.resolve(PACK).resolve("20260101_000000"))
                + RunPruner.directorySize(tmp.resolve(PACK).resolve("20260102_000000"))
                + RunPruner.directorySize(tmp.resolve(PACK).resolve("20260105_000000"))
                + RunPruner.directorySize(tmp.resolve(PACK).resolve("20260106_000000"));

        RunPruner.Result result = RunPruner.prune(tmp, PACK, 2, current, false);

        assertEquals(List.of("20260101_000000", "20260102_000000", "20260105_000000", "20260106_000000"),
                ids(result.deleted()));
        assertEquals(List.of("20260103_000000", "20260104_000000"), ids(result.kept()));
        assertEquals(expectedBytes, result.bytesFreed());
        assertFalse(Files.exists(tmp.resolve(PACK).resolve("20260101_000000")));
        assertTrue(Files.exists(current.resolve("manifest.json")));
        assertTrue(Files.exists(tmp.resolve(PACK).resolve("20260103_000000")));
    }

    @Test
    void aKeepFileProtectsItsRun() throws Exception {
        run("20260101_000000", complete("20260101_000000"));
        run("20260102_000000", complete("20260102_000000"));
        Path pinned = run("20260103_000000", complete("20260103_000000"));
        Files.writeString(pinned.resolve(".keep"), "");
        run("20260104_000000", complete("20260104_000000"));
        Path current = tmp.resolve(PACK).resolve("20260104_000000");

        RunPruner.Result result = RunPruner.prune(tmp, PACK, 1, current, false);

        assertEquals(List.of("20260101_000000", "20260102_000000"), ids(result.deleted()));
        assertTrue(Files.exists(pinned));
        assertTrue(Files.exists(current));
    }

    @Test
    void theCurrentRunIsNeverDeletedEvenWhenOverTheLimit() throws Exception {
        run("20260101_000000", complete("20260101_000000"));
        run("20260102_000000", complete("20260102_000000"));
        Path current = run("20260103_000000", complete("20260103_000000"));

        RunPruner.Result result = RunPruner.prune(tmp, PACK, 1, current, false);

        assertEquals(List.of("20260101_000000", "20260102_000000"), ids(result.deleted()));
        assertTrue(Files.exists(current));
    }

    @Test
    void dryRunListsWithoutDeleting() throws Exception {
        run("20260101_000000", complete("20260101_000000"));
        run("20260102_000000", complete("20260102_000000"));
        Path current = tmp.resolve(PACK).resolve("20260102_000000");
        long oldSize = RunPruner.directorySize(tmp.resolve(PACK).resolve("20260101_000000"));

        RunPruner.Result result = RunPruner.prune(tmp, PACK, 1, current, true);

        assertEquals(List.of("20260101_000000"), ids(result.deleted()));
        assertEquals(oldSize, result.bytesFreed());
        assertTrue(Files.exists(tmp.resolve(PACK).resolve("20260101_000000")));
    }

    @Test
    void zeroKeepRunsDeletesNothing() throws Exception {
        run("20260101_000000", complete("20260101_000000"));
        run("20260102_000000", complete("20260102_000000"));
        run("20260103_000000", null);

        RunPruner.Result result = RunPruner.prune(tmp, PACK, 0, null, false);

        assertTrue(result.deleted().isEmpty());
        assertTrue(Files.exists(tmp.resolve(PACK).resolve("20260101_000000")));
        assertTrue(Files.exists(tmp.resolve(PACK).resolve("20260103_000000")));
    }

    @Test
    void unfinishedRunsStayWhenNoCompleteRunExists() throws Exception {
        run("20260101_000000", null);
        run("20260102_000000", cancelled("20260102_000000"));

        RunPruner.Result result = RunPruner.prune(tmp, PACK, 1, null, false);

        assertTrue(result.deleted().isEmpty());
    }

    @Test
    void missingPackFolderIsHarmless() {
        RunPruner.Result result = RunPruner.prune(tmp, "nope", 2, null, false);
        assertTrue(result.deleted().isEmpty());
        assertEquals(0, result.bytesFreed());
    }
}
