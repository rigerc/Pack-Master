package com.packmaster.common.progress;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ProgressDisplayHelpersTest {

    @Test
    void milestonesFireOncePerBoundaryAndSkipOneHundred() {
        MilestoneTracker tracker = new MilestoneTracker(10);
        assertEquals(-1, tracker.crossed(0.05));
        assertEquals(10, tracker.crossed(0.12));
        assertEquals(-1, tracker.crossed(0.19));
        // jumping several boundaries reports only the latest
        assertEquals(40, tracker.crossed(0.43));
        assertEquals(-1, tracker.crossed(0.41));
        assertEquals(90, tracker.crossed(0.999));
        assertEquals(-1, tracker.crossed(1.0));
    }

    @Test
    void gatePassesOncePerInterval() {
        AtomicLong now = new AtomicLong(0);
        IntervalGate gate = new IntervalGate(now::get, 250);
        assertTrue(gate.tryPass());
        assertFalse(gate.tryPass());
        now.set(249);
        assertFalse(gate.tryPass());
        now.set(250);
        assertTrue(gate.tryPass());
    }

    @Test
    void formatsDurationsAndSummaries() {
        assertEquals("42s", ProgressFormat.duration(42_500));
        assertEquals("1m 05s", ProgressFormat.duration(65_000));
        assertEquals("2h 03m", ProgressFormat.duration((2 * 60 + 3) * 60_000L));

        ProgressJob job = new ProgressJob("dump-1", ProgressJob.Kind.DUMP, "full dump", "t", () -> 0L);
        job.plan(4);
        job.begin("items").finish();
        ProgressJob.Step step = job.begin("recipes");
        step.setTotal(4);
        step.advance(2);
        assertEquals("Dump 37% (1/4) · recipes 2/4", ProgressFormat.summary(job));
    }
}
