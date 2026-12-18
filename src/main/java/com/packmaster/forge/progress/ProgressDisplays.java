package com.packmaster.forge.progress;

import com.packmaster.PackMaster;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.common.progress.IntervalGate;
import com.packmaster.common.progress.MilestoneTracker;
import com.packmaster.common.progress.ProgressDisplayMode;
import com.packmaster.common.progress.ProgressFormat;
import com.packmaster.common.progress.ProgressJob;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Shows running jobs: a command run to the person who started it, an
 * automatic (world-load) run to every online operator. Displays poll their job
 * from the server tick ({@link #tick}), so the worker threads that report
 * progress never touch the network or the server thread.
 */
public final class ProgressDisplays {

    /** How long the finished boss bar stays on screen. */
    private static final long BOSS_BAR_LINGER_MS = 3000;

    private static final List<Display> DISPLAYS = new CopyOnWriteArrayList<>();

    private ProgressDisplays() {}

    /**
     * Shows {@code job} to whoever ran the command: a player gets the configured
     * display; the console or RCON get a chat line at every 10%.
     */
    public static void attach(ProgressJob job, CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            DISPLAYS.add(new MilestoneDisplay(job, (server, msg) -> source.sendSystemMessage(msg)));
            return;
        }
        UUID playerId = player.getUUID();
        addPlayerDisplay(job, server -> {
            ServerPlayer p = server.getPlayerList().getPlayer(playerId);
            return p == null ? List.of() : List.of(p);
        });
    }

    /**
     * Shows a run nobody started from a command (world load): the configured
     * display for every online operator, including ones who join while it runs,
     * a chat line to them when it ends, and a log line at every 10%.
     */
    public static void attachAutomatic(ProgressJob job) {
        DISPLAYS.add(new MilestoneDisplay(job, (server, msg) -> PackMaster.LOGGER.info(msg.getString())));
        if (PackMasterConfig.PROGRESS_DISPLAY.get() == ProgressDisplayMode.NONE) return;
        addPlayerDisplay(job, ProgressDisplays::operators);
        DISPLAYS.add(new FinishNotice(job, ProgressDisplays::operators));
    }

    private static void addPlayerDisplay(ProgressJob job, Function<MinecraftServer, Collection<ServerPlayer>> viewers) {
        long interval = PackMasterConfig.PROGRESS_UPDATE_INTERVAL_MS.get();
        switch (PackMasterConfig.PROGRESS_DISPLAY.get()) {
            case BOSSBAR -> DISPLAYS.add(new BossBarDisplay(job, viewers, interval));
            case ACTIONBAR -> DISPLAYS.add(new ActionBarDisplay(job, viewers, interval));
            case CHAT -> DISPLAYS.add(new MilestoneDisplay(job, (server, msg) -> {
                for (ServerPlayer p : viewers.apply(server)) p.sendSystemMessage(msg);
            }));
            case NONE -> { }
        }
    }

    /** Online players who may run {@code /pm} (operator level 2), plus the singleplayer host. */
    private static Collection<ServerPlayer> operators(MinecraftServer server) {
        List<ServerPlayer> ops = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.hasPermissions(2) || server.isSingleplayerOwner(p.getGameProfile())) ops.add(p);
        }
        return ops;
    }

    /** Refreshes every display. Call once per server tick, on the server thread. */
    public static void tick(MinecraftServer server) {
        if (DISPLAYS.isEmpty()) return;
        for (Display display : DISPLAYS) {
            boolean keep;
            try {
                keep = display.tick(server);
            } catch (RuntimeException e) {
                PackMaster.LOGGER.warn("Progress display failed; removing it", e);
                keep = false;
            }
            if (!keep) {
                display.close();
                DISPLAYS.remove(display);
            }
        }
    }

    /** Removes every display, e.g. when the server stops. */
    public static void clear() {
        for (Display display : DISPLAYS) display.close();
        DISPLAYS.clear();
    }

    private interface Display {
        /** @return false when the display is done and should be removed */
        boolean tick(MinecraftServer server);

        default void close() { }
    }

    private static Component prefixed(String text) {
        return Component.literal("[Pack Master] " + text).withStyle(ChatFormatting.GRAY);
    }

    /** A boss bar only its viewers see. Turns green, yellow or red when the job ends, then closes. */
    private static final class BossBarDisplay implements Display {
        private final ProgressJob job;
        private final Function<MinecraftServer, Collection<ServerPlayer>> viewers;
        private final IntervalGate gate;
        private final ServerBossEvent bar;
        private long closeAtMs = -1;

        BossBarDisplay(ProgressJob job, Function<MinecraftServer, Collection<ServerPlayer>> viewers,
                       long intervalMs) {
            this.job = job;
            this.viewers = viewers;
            this.gate = new IntervalGate(System::currentTimeMillis, intervalMs);
            this.bar = new ServerBossEvent(Component.literal("Pack Master · " + job.kind().label() + " starting"),
                    BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
            this.bar.setProgress(0f);
        }

        @Override
        public boolean tick(MinecraftServer server) {
            syncViewer(server);
            long now = System.currentTimeMillis();
            if (job.isRunning()) {
                if (gate.tryPass()) {
                    bar.setName(Component.literal("Pack Master · " + ProgressFormat.summary(job)));
                    bar.setProgress((float) job.fraction());
                }
                return true;
            }
            if (closeAtMs < 0) {
                String label = job.kind().label();
                switch (job.state()) {
                    case COMPLETED -> {
                        bar.setName(Component.literal("Pack Master · " + label + " complete in "
                                + ProgressFormat.duration(job.elapsedMs())));
                        bar.setColor(BossEvent.BossBarColor.GREEN);
                    }
                    case CANCELLED -> {
                        bar.setName(Component.literal("Pack Master · " + label + " cancelled at "
                                + ProgressFormat.percent(job) + "%"));
                        bar.setColor(BossEvent.BossBarColor.YELLOW);
                    }
                    default -> {
                        bar.setName(Component.literal("Pack Master · " + label + " failed"));
                        bar.setColor(BossEvent.BossBarColor.RED);
                    }
                }
                bar.setProgress((float) job.fraction());
                closeAtMs = now + BOSS_BAR_LINGER_MS;
            }
            return now < closeAtMs;
        }

        /**
         * Shows the bar to exactly the current viewers: adds players who joined or
         * relogged (a relog is a new ServerPlayer), removes ones who left.
         */
        private void syncViewer(MinecraftServer server) {
            Collection<ServerPlayer> wanted = viewers.apply(server);
            for (ServerPlayer shown : List.copyOf(bar.getPlayers())) {
                if (!wanted.contains(shown)) bar.removePlayer(shown);
            }
            for (ServerPlayer p : wanted) {
                if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
            }
        }

        @Override
        public void close() {
            bar.removeAllPlayers();
        }
    }

    /** A line above the viewers' hotbar. The finish message follows in chat. */
    private static final class ActionBarDisplay implements Display {
        private final ProgressJob job;
        private final Function<MinecraftServer, Collection<ServerPlayer>> viewers;
        private final IntervalGate gate;

        ActionBarDisplay(ProgressJob job, Function<MinecraftServer, Collection<ServerPlayer>> viewers,
                         long intervalMs) {
            this.job = job;
            this.viewers = viewers;
            this.gate = new IntervalGate(System::currentTimeMillis, intervalMs);
        }

        @Override
        public boolean tick(MinecraftServer server) {
            if (!job.isRunning()) return false;
            if (gate.tryPass()) {
                Component line = Component.literal(ProgressFormat.summary(job)).withStyle(ChatFormatting.AQUA);
                for (ServerPlayer player : viewers.apply(server)) player.displayClientMessage(line, true);
            }
            return true;
        }
    }

    /** A text line at every 10%: chat for players, console or RCON, or the server log. */
    private static final class MilestoneDisplay implements Display {
        private final ProgressJob job;
        private final BiConsumer<MinecraftServer, Component> sink;
        private final MilestoneTracker milestones = new MilestoneTracker(10);

        MilestoneDisplay(ProgressJob job, BiConsumer<MinecraftServer, Component> sink) {
            this.job = job;
            this.sink = sink;
        }

        @Override
        public boolean tick(MinecraftServer server) {
            if (!job.isRunning()) return false;
            if (milestones.crossed(job.fraction()) >= 0) {
                sink.accept(server, prefixed(ProgressFormat.summary(job)));
            }
            return true;
        }
    }

    /**
     * The chat line that ends an automatic run, which has no command to report
     * its result: sent once to the viewers online when the job ends.
     */
    private static final class FinishNotice implements Display {
        private final ProgressJob job;
        private final Function<MinecraftServer, Collection<ServerPlayer>> viewers;

        FinishNotice(ProgressJob job, Function<MinecraftServer, Collection<ServerPlayer>> viewers) {
            this.job = job;
            this.viewers = viewers;
        }

        @Override
        public boolean tick(MinecraftServer server) {
            if (job.isRunning()) return true;
            String title = job.title().isEmpty() ? job.kind().label()
                    : Character.toUpperCase(job.title().charAt(0)) + job.title().substring(1);
            String took = ProgressFormat.duration(job.elapsedMs());
            Component line = switch (job.state()) {
                case COMPLETED -> Component.literal("[Pack Master] " + title + " complete in " + took)
                        .withStyle(ChatFormatting.GREEN);
                case CANCELLED -> Component.literal("[Pack Master] " + title + " cancelled at "
                        + ProgressFormat.percent(job) + "%").withStyle(ChatFormatting.YELLOW);
                default -> Component.literal("[Pack Master] " + title + " failed"
                        + (job.failureReason() != null ? ": " + job.failureReason() : "")
                        + " (see the server log)").withStyle(ChatFormatting.RED);
            };
            for (ServerPlayer p : viewers.apply(server)) p.sendSystemMessage(line);
            return false;
        }
    }
}
