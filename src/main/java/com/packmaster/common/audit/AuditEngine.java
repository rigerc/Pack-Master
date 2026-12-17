package com.packmaster.common.audit;

import com.packmaster.PackMaster;
import com.packmaster.common.progress.ProgressJob;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class AuditEngine {

    private final String modVersion;
    private final List<Auditor> auditors;

    public AuditEngine(String modVersion, List<Auditor> auditors) {
        this.modVersion = modVersion;
        this.auditors = List.copyOf(auditors);
    }

    /** Number of progress steps {@link #runAll(Path, ProgressJob)} runs: one per auditor. */
    public int stepCount() {
        return auditors.size();
    }

    public AuditResult runAll(Path gameDir) {
        return runAll(gameDir, ProgressJob.untracked(ProgressJob.Kind.AUDIT));
    }

    /**
     * Runs every auditor, reporting one step per auditor to {@code job}; the
     * caller plans those steps ({@link #stepCount()}). Stops before the next
     * auditor when the job is cancelled and returns the findings so far.
     */
    public AuditResult runAll(Path gameDir, ProgressJob job) {
        AuditContext context = new AuditContext(gameDir);
        List<AuditFinding> allFindings = new ArrayList<>();

        // Run standard auditors
        for (Auditor auditor : auditors) {
            if (auditor.isPostProcessor()) continue;
            if (job.isCancelRequested()) break;
            ProgressJob.Step step = job.begin("audit: " + auditor.getDisplayName());
            try {
                runAuditor(auditor, context, allFindings);
            } finally {
                step.finish();
            }
        }

        // Run post-processors over accumulated findings via the SPI (no hard-coded instanceof).
        for (Auditor postProcessor : auditors) {
            if (!postProcessor.isPostProcessor()) continue;
            if (job.isCancelRequested()) break;
            ProgressJob.Step step = job.begin("audit: " + postProcessor.getDisplayName());
            try {
                runPostProcessor(postProcessor, context, allFindings);
            } finally {
                step.finish();
            }
        }

        AuditResult result = new AuditResult(modVersion, allFindings);
        if (job.isCancelRequested()) {
            PackMaster.LOGGER.warn("[Audit] Cancelled: {} findings collected before stopping", allFindings.size());
        } else {
            PackMaster.LOGGER.info("[Audit] Complete: {} errors, {} warnings, {} info",
                result.totalErrors(), result.totalWarnings(), result.totalInfos());
        }
        return result;
    }

    private static void runAuditor(Auditor auditor, AuditContext context, List<AuditFinding> allFindings) {
        if (!auditor.isApplicable(context)) {
            PackMaster.LOGGER.info("[Audit] Skipping (not applicable): {}", auditor.getDisplayName());
            allFindings.add(new AuditFinding(
                AuditFinding.Severity.INFO,
                auditor.getId(),
                "Auditor skipped — prerequisites not present",
                "isApplicable=false"
            ));
            return;
        }
        PackMaster.LOGGER.info("[Audit] Running: {}", auditor.getDisplayName());
        try {
            List<AuditFinding> findings = auditor.audit(context);
            allFindings.addAll(findings);
            PackMaster.LOGGER.info("[Audit] {} completed: {} finding(s)",
                auditor.getDisplayName(), findings.size());
        } catch (Exception e) {
            PackMaster.LOGGER.error("[Audit] {} failed with exception", auditor.getDisplayName(), e);
            allFindings.add(new AuditFinding(
                AuditFinding.Severity.ERROR,
                auditor.getId(),
                "Auditor threw an unhandled exception: " + e.getMessage(),
                e.getClass().getName()
            ));
        }
    }

    private static void runPostProcessor(Auditor postProcessor, AuditContext context,
                                         List<AuditFinding> allFindings) {
        if (!postProcessor.isApplicable(context)) {
            PackMaster.LOGGER.info("[Audit] Skipping post-processor (not applicable): {}", postProcessor.getDisplayName());
            return;
        }
        PackMaster.LOGGER.info("[Audit] Running post-processor: {}", postProcessor.getDisplayName());
        try {
            List<AuditFinding> extra = postProcessor.postProcess(allFindings, context);
            if (extra != null && !extra.isEmpty()) allFindings.addAll(extra);
        } catch (Exception e) {
            PackMaster.LOGGER.error("[Audit] Post-processor '{}' failed",
                postProcessor.getId(), e);
        }
    }
}
