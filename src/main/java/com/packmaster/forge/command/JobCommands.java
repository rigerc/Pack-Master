package com.packmaster.forge.command;

import com.mojang.brigadier.context.CommandContext;
import com.packmaster.common.progress.ProgressFormat;
import com.packmaster.common.progress.ProgressJob;
import com.packmaster.common.progress.ProgressRegistry;
import com.packmaster.forge.progress.ProgressDisplays;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import java.util.Optional;

/** {@code /pm status} and {@code /pm dump|audit cancel}, plus the shared job start used by the commands. */
public final class JobCommands {

    private JobCommands() {}

    /**
     * Starts a tracked job and shows its progress to {@code source}. Sends a
     * failure and returns empty when a job of that kind is already running.
     */
    public static Optional<ProgressJob> start(CommandSourceStack source, ProgressJob.Kind kind, String title) {
        Optional<ProgressJob> started = ProgressRegistry.GLOBAL.tryStart(kind, title, source.getTextName());
        if (started.isEmpty()) {
            String noun = kind.label().toLowerCase();
            String detail = ProgressRegistry.GLOBAL.active(kind)
                    .map(running -> " (started by " + running.startedBy() + ", "
                            + ProgressFormat.percent(running) + "%)")
                    .orElse("");
            source.sendFailure(Component.literal("[Pack Master] A " + noun + " is already running" + detail
                    + ". Use /pm status to follow it, or /pm " + noun + " cancel to stop it."));
            return Optional.empty();
        }
        ProgressDisplays.attach(started.get(), source);
        return started;
    }

    /** Fails a job a worker left running (an uncaught error), so it cannot block later runs. */
    public static void ensureEnded(ProgressJob job) {
        if (job.isRunning()) job.fail("ended unexpectedly");
    }

    public static int cancel(CommandContext<CommandSourceStack> ctx, ProgressJob.Kind kind) {
        CommandSourceStack source = ctx.getSource();
        String noun = kind.label().toLowerCase();
        Optional<ProgressJob> active = ProgressRegistry.GLOBAL.active(kind).filter(ProgressJob::isRunning);
        if (active.isEmpty()) {
            source.sendFailure(Component.literal("[Pack Master] No " + noun + " is running."));
            return 0;
        }
        ProgressJob job = active.get();
        if (!job.requestCancel(source.getTextName())) {
            source.sendFailure(Component.literal("[Pack Master] The " + noun + " is already stopping."));
            return 0;
        }
        String keeps = kind == ProgressJob.Kind.DUMP
                ? " Files written so far stay in the run folder, which manifest.json marks as cancelled."
                : " No audit report is written.";
        source.sendSuccess(() -> Component.literal("[Pack Master] Cancelling the " + noun + " started by "
                        + job.startedBy() + " at " + ProgressFormat.percent(job) + "%. It stops at the next safe point."
                        + keeps)
                .withStyle(ChatFormatting.YELLOW), true);
        return 1;
    }

    public static int status(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        boolean any = false;
        for (ProgressJob.Kind kind : ProgressJob.Kind.values()) {
            Optional<ProgressJob> active = ProgressRegistry.GLOBAL.active(kind).filter(ProgressJob::isRunning);
            if (active.isPresent()) {
                any = true;
                ProgressJob job = active.get();
                source.sendSuccess(() -> Component.literal("[Pack Master] " + kind.label() + " running: "
                        + ProgressFormat.summary(job)).withStyle(ChatFormatting.AQUA), false);
                String eta = job.etaMs().map(ms -> " · about " + ProgressFormat.duration(ms) + " left").orElse("");
                source.sendSuccess(() -> Component.literal("  Started by " + job.startedBy() + ", "
                        + ProgressFormat.duration(job.elapsedMs()) + " ago" + eta)
                        .withStyle(ChatFormatting.GRAY), false);
                if (job.isCancelRequested()) {
                    source.sendSuccess(() -> Component.literal("  Stopping (cancelled by " + job.cancelledBy() + ")")
                            .withStyle(ChatFormatting.YELLOW), false);
                }
                continue;
            }
            Optional<ProgressJob> last = ProgressRegistry.GLOBAL.lastFinished(kind);
            if (last.isPresent()) {
                any = true;
                ProgressJob job = last.get();
                source.sendSuccess(() -> Component.literal("[Pack Master] Last " + kind.label().toLowerCase()
                        + ": " + outcome(job) + ", " + ProgressFormat.duration(job.sinceEndMs())
                        + " ago (started by " + job.startedBy() + ")")
                        .withStyle(color(job)), false);
            }
        }
        if (!any) {
            source.sendSuccess(() -> Component.literal("[Pack Master] No dump or audit has run since the server started.")
                    .withStyle(ChatFormatting.GRAY), false);
        }
        return 1;
    }

    private static String outcome(ProgressJob job) {
        String took = ProgressFormat.duration(job.elapsedMs());
        return switch (job.state()) {
            case COMPLETED -> "completed in " + took;
            case CANCELLED -> "cancelled at " + ProgressFormat.percent(job) + "% after " + took
                    + (job.cancelledBy() != null ? " by " + job.cancelledBy() : "");
            case FAILED -> "failed after " + took
                    + (job.failureReason() != null ? ": " + job.failureReason() : "");
            case RUNNING -> "running";
        };
    }

    private static ChatFormatting color(ProgressJob job) {
        return switch (job.state()) {
            case COMPLETED -> ChatFormatting.GREEN;
            case CANCELLED -> ChatFormatting.YELLOW;
            default -> ChatFormatting.RED;
        };
    }
}
