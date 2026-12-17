package com.packmaster.common.progress;

/** Text helpers shared by the progress displays, status command and tests. */
public final class ProgressFormat {

    private ProgressFormat() {}

    public static int percent(ProgressJob job) {
        return (int) Math.floor(job.fraction() * 100);
    }

    /** e.g. {@code "Dump 45% (15/33) · recipes 3120/8044"}. */
    public static String summary(ProgressJob job) {
        int done = job.completedSteps();
        int total = Math.max(job.plannedSteps(), done);
        return job.kind().label() + " " + percent(job) + "% (" + done + "/" + total + ") · "
                + job.currentActivity();
    }

    /** e.g. {@code "1m 05s"}, {@code "42s"}. */
    public static String duration(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        if (seconds < 60) return seconds + "s";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + "m " + String.format("%02d", seconds % 60) + "s";
        return (minutes / 60) + "h " + String.format("%02d", minutes % 60) + "m";
    }
}
