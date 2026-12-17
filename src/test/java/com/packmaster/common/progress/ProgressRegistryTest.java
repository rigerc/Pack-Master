package com.packmaster.common.progress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProgressRegistryTest {

    private final ProgressRegistry registry = new ProgressRegistry(() -> 0L);

    @Test
    void refusesASecondJobOfTheSameKindWhileOneRuns() {
        ProgressJob first = registry.tryStart(ProgressJob.Kind.DUMP, "full dump", "a").orElseThrow();
        assertTrue(registry.tryStart(ProgressJob.Kind.DUMP, "items", "b").isEmpty());
        assertEquals(first, registry.active(ProgressJob.Kind.DUMP).orElseThrow());
    }

    @Test
    void aDumpAndAnAuditMayRunTogether() {
        assertTrue(registry.tryStart(ProgressJob.Kind.DUMP, "full dump", "a").isPresent());
        assertTrue(registry.tryStart(ProgressJob.Kind.AUDIT, "audit", "a").isPresent());
        assertEquals(2, registry.active().size());
    }

    @Test
    void aFinishedJobFreesTheSlotAndBecomesTheLastOne() {
        ProgressJob first = registry.tryStart(ProgressJob.Kind.DUMP, "full dump", "a").orElseThrow();
        first.complete();
        assertTrue(registry.active(ProgressJob.Kind.DUMP).isEmpty());
        assertEquals(first, registry.lastFinished(ProgressJob.Kind.DUMP).orElseThrow());

        ProgressJob second = registry.tryStart(ProgressJob.Kind.DUMP, "items", "b").orElseThrow();
        assertNotEquals(first.id(), second.id());
    }

    @Test
    void cancelAllAsksEveryRunningJobToStop() {
        ProgressJob dump = registry.tryStart(ProgressJob.Kind.DUMP, "full dump", "a").orElseThrow();
        ProgressJob audit = registry.tryStart(ProgressJob.Kind.AUDIT, "audit", "a").orElseThrow();
        registry.cancelAll("server stopping");
        assertTrue(dump.isCancelRequested());
        assertTrue(audit.isCancelRequested());
        assertEquals("server stopping", dump.cancelledBy());
    }
}
