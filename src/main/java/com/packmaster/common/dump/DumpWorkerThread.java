package com.packmaster.common.dump;

import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;

/**
 * A thread of the dump pool. Dumpers split their entries across the pool only
 * when they run on one of these, so they never borrow the common pool or the
 * server thread.
 */
public final class DumpWorkerThread extends ForkJoinWorkerThread {

    DumpWorkerThread(ForkJoinPool pool) {
        super(pool);
        setName("PackMasterDump-" + getPoolIndex());
        setDaemon(true);
    }

    /** True when the current thread belongs to a dump pool, where entries can be split across threads. */
    public static boolean current() {
        return Thread.currentThread() instanceof DumpWorkerThread;
    }
}
