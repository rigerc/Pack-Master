package com.packmaster.common.progress;

/**
 * Decides when a text display (chat, console, log) should print: once each time
 * progress crosses a new {@code stepPercent} boundary, so a long run prints about
 * ten lines instead of one per update.
 */
public final class MilestoneTracker {

    private final int stepPercent;
    private int lastReported = 0;

    public MilestoneTracker(int stepPercent) {
        this.stepPercent = Math.max(1, stepPercent);
    }

    /**
     * Returns the milestone just crossed (e.g. 40), or -1 when progress has not
     * reached a new one since the last call. 100 is never reported: the finish
     * message covers it.
     */
    public synchronized int crossed(double fraction) {
        int percent = (int) Math.floor(fraction * 100);
        int milestone = (percent / stepPercent) * stepPercent;
        if (milestone <= lastReported || milestone >= 100) return -1;
        lastReported = milestone;
        return milestone;
    }
}
