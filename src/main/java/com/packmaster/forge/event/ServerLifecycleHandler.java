package com.packmaster.forge.event;

import com.packmaster.PackMaster;
import com.packmaster.common.analysis.GameDataIndex;
import com.packmaster.common.audit.*;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.common.dump.DumpRequest;
import com.packmaster.common.dump.DumpRunner;
import com.packmaster.common.lag.LagSessionManager;
import com.packmaster.common.progress.ProgressJob;
import com.packmaster.common.progress.ProgressRegistry;
import com.packmaster.forge.AuditorRegistration;
import com.packmaster.forge.DumperRegistration;
import com.packmaster.forge.command.AuditCommands;
import com.packmaster.forge.progress.ProgressDisplays;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.bus.api.SubscribeEvent;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

public class ServerLifecycleHandler {

    private static boolean dumpersRegistered = false;
    private static boolean auditorsRegistered = false;

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        if (!dumpersRegistered) {
            DumperRegistration.registerAll();
            dumpersRegistered = true;
            PackMaster.LOGGER.info("Registered all dataset dumpers");
        }
        if (!auditorsRegistered) {
            AuditorRegistration.registerAll();
            auditorsRegistered = true;
            PackMaster.LOGGER.info("Registered all auditors");
        }
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        // Fresh server instance means any cached game-data index is stale.
        GameDataIndex.invalidate();

        // Integrated-server re-entry (leave world → open another) would otherwise
        // orphan the prior LagSessionManager. Shutdown before re-init.
        if (LagSessionManager.getInstance() != null) {
            LagSessionManager.shutdown();
        }
        LagSessionManager.initialize(PackMasterConfig.LAG_RING_BUFFER_SIZE_TICKS.get());

        MinecraftServer server = event.getServer();

        CompletableFuture<Void> dumpFuture = CompletableFuture.completedFuture(null);
        if (PackMasterConfig.DUMP_ON_WORLD_LOAD.get()) {
            var started = ProgressRegistry.GLOBAL.tryStart(ProgressJob.Kind.DUMP, "world-load dump", "world load");
            if (started.isEmpty()) {
                PackMaster.LOGGER.warn("dump_on_world_load: a dump is already running, skipping the automatic dump");
            } else {
                PackMaster.LOGGER.info("dump_on_world_load is enabled, starting automatic dump (/pm dump cancel to stop)...");
                ProgressJob job = started.get();
                // Shown to online operators (and the singleplayer host) and logged.
                ProgressDisplays.attachAutomatic(job);

                dumpFuture = CompletableFuture.runAsync(() -> {
                    try {
                        DumpRequest request = DumpRequest.builder()
                                .dumpAll(true)
                                .build();
                        Path gameDir = server.getServerDirectory();
                        DumpRunner.DumpRunResult result = DumpRunner.execute(request, server, gameDir, job);
                        job.complete();
                        PackMaster.LOGGER.info("Auto-dump {}: {} entries, {} files in {}ms",
                                result.isCancelled() ? "cancelled" : "complete",
                                result.getTotalEntries(), result.getTotalFiles(), result.getTotalDurationMs());
                    } catch (Exception e) {
                        PackMaster.LOGGER.error("Auto-dump failed", e);
                        job.fail(e.getMessage());
                    } finally {
                        if (job.isRunning()) job.fail("ended unexpectedly");
                    }
                });
            }
        }

        if (PackMasterConfig.AUDIT_ON_WORLD_LOAD.get()) {
            PackMaster.LOGGER.info("audit_on_world_load is enabled, scheduling automatic audit...");

            dumpFuture.thenRunAsync(() -> {
                java.util.List<Auditor> auditors = AuditCommands.resolveAuditors(java.util.List.of());
                if (auditors.isEmpty()) return;
                var started = ProgressRegistry.GLOBAL.tryStart(ProgressJob.Kind.AUDIT, "world-load audit", "world load");
                if (started.isEmpty()) {
                    PackMaster.LOGGER.warn("audit_on_world_load: an audit is already running, skipping the automatic audit");
                    return;
                }
                ProgressJob job = started.get();
                ProgressDisplays.attachAutomatic(job);
                try {
                    String version = AuditCommands.getModVersion();
                    AuditEngine engine = new AuditEngine(version, auditors);
                    job.plan(engine.stepCount());
                    Path gameDir = server.getServerDirectory();
                    AuditResult result = engine.runAll(gameDir, job);
                    if (job.isCancelRequested()) {
                        PackMaster.LOGGER.info("Auto-audit cancelled; no report written");
                    } else {
                        Path outputRoot = gameDir.resolve(PackMasterConfig.OUTPUT_ROOT.get());
                        AuditReport.write(result, outputRoot);
                        PackMaster.LOGGER.info("Auto-audit complete: {} errors, {} warnings, {} info",
                            result.totalErrors(), result.totalWarnings(), result.totalInfos());
                    }
                    job.complete();
                } catch (Exception e) {
                    PackMaster.LOGGER.error("Auto-audit failed", e);
                    job.fail(e.getMessage());
                } finally {
                    if (job.isRunning()) job.fail("ended unexpectedly");
                }
            });
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        // A dump still running would wait on server-thread tasks that will never run.
        ProgressRegistry.GLOBAL.cancelAll("server stopping");
        ProgressDisplays.clear();
        LagSessionManager.shutdown();
        GameDataIndex.invalidate();
    }
}
