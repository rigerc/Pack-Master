package com.packmaster.common.progress;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ProgressJobTest {

    private final AtomicLong now = new AtomicLong(1_000);

    private ProgressJob job() {
        return new ProgressJob("dump-1", ProgressJob.Kind.DUMP, "full dump", "tester", now::get);
    }

    @Test
    void fractionCountsFinishedStepsAndSubProgressOfActiveOnes() {
        ProgressJob job = job();
        job.plan(4);
        job.begin("items").finish();
        ProgressJob.Step recipes = job.begin("recipes");
        recipes.setTotal(10);
        recipes.advance(5);

        // 1 finished + 0.5 of an active step, out of 4
        assertEquals(1.5 / 4, job.fraction(), 1e-9);
        assertEquals("recipes 5/10", job.currentActivity());
    }

    @Test
    void stepsBeyondThePlanNeverPushProgressPastTheEnd() {
        ProgressJob job = job();
        job.plan(1);
        job.begin("a").finish();
        job.begin("b").finish();
        job.begin("c");
        assertTrue(job.fraction() < 1.0);
        assertEquals(2, job.completedSteps());
    }

    @Test
    void onlyACompletedJobReportsOneHundredPercent() {
        ProgressJob job = job();
        job.plan(1);
        job.begin("only").finish();
        assertTrue(job.fraction() < 1.0);
        job.complete();
        assertEquals(1.0, job.fraction());
        assertEquals(ProgressJob.State.COMPLETED, job.state());
    }

    @Test
    void finishingAStepTwiceCountsOnce() {
        ProgressJob job = job();
        job.plan(2);
        ProgressJob.Step step = job.begin("items");
        step.finish();
        step.finish();
        assertEquals(1, job.completedSteps());
    }

    @Test
    void currentActivityNamesTheLatestStepAndHowManyOthersRun() {
        ProgressJob job = job();
        job.plan(3);
        job.begin("items");
        job.begin("blocks");
        job.begin("fluids");
        assertEquals("fluids (+2 more)", job.currentActivity());
    }

    @Test
    void concurrentReportingGivesExactCounts() throws Exception {
        ProgressJob job = job();
        int steps = 64;
        int unitsPerStep = 1_000;
        job.plan(steps);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < steps; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    ProgressJob.Step step = job.begin("step-" + n);
                    step.setTotal(unitsPerStep);
                    for (int u = 0; u < unitsPerStep; u++) step.advance();
                    assertEquals(unitsPerStep, step.done());
                    step.finish();
                }));
            }
            for (Future<?> f : futures) f.get();
        } finally {
            pool.shutdown();
        }
        assertEquals(steps, job.completedSteps());
        assertEquals("starting", job.currentActivity());
    }

    @Test
    void cancelIsRequestedOnceAndEndsAsCancelled() {
        ProgressJob job = job();
        assertTrue(job.requestCancel("op"));
        assertFalse(job.requestCancel("op2"));
        assertEquals("op", job.cancelledBy());
        assertThrows(CancellationException.class, job::checkCancelled);
        ProgressJob.Step step = job.begin("items");
        assertThrows(CancellationException.class, step::checkCancelled);

        job.complete();
        assertEquals(ProgressJob.State.CANCELLED, job.state());
        assertFalse(job.requestCancel("late"));
    }

    @Test
    void failureKeepsItsReasonAndTheFirstEndWins() {
        ProgressJob job = job();
        job.fail("disk full");
        job.complete();
        assertEquals(ProgressJob.State.FAILED, job.state());
        assertEquals("disk full", job.failureReason());
    }

    @Test
    void etaAppearsOnceEnoughHasRun() {
        ProgressJob job = job();
        job.plan(4);
        assertTrue(job.etaMs().isEmpty());
        job.begin("a").finish();
        now.addAndGet(10_000);
        // a quarter done in 10s: about 30s left
        assertEquals(30_000L, job.etaMs().orElseThrow());
    }

    @Test
    void elapsedStopsWhenTheJobEnds() {
        ProgressJob job = job();
        now.addAndGet(5_000);
        job.complete();
        now.addAndGet(60_000);
        assertEquals(5_000, job.elapsedMs());
        assertEquals(60_000, job.sinceEndMs());
    }
}
