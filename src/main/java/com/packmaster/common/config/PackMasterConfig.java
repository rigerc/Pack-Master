package com.packmaster.common.config;

import com.packmaster.common.progress.ProgressDisplayMode;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;

public class PackMasterConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.ConfigValue<String> OUTPUT_ROOT;
    public static final ModConfigSpec.BooleanValue PRETTY_JSON;
    public static final ModConfigSpec.BooleanValue INCLUDE_INDEXES;
    public static final ModConfigSpec.BooleanValue INCLUDE_CHECKSUMS;
    public static final ModConfigSpec.IntValue MAX_PARALLELISM;
    public static final ModConfigSpec.BooleanValue DUMP_ON_WORLD_LOAD;
    public static final ModConfigSpec.BooleanValue DURABLE_WRITES;
    public static final ModConfigSpec.IntValue KEEP_RUNS;
    public static final ModConfigSpec.IntValue MIN_FREE_DISK_MB;

    // Progress display
    public static final ModConfigSpec.EnumValue<ProgressDisplayMode> PROGRESS_DISPLAY;
    public static final ModConfigSpec.IntValue PROGRESS_UPDATE_INTERVAL_MS;

    // Lag diagnostics
    public static final ModConfigSpec.BooleanValue DEV_MODE;
    public static final ModConfigSpec.BooleanValue ALLOW_LAG_COMMANDS;
    public static final ModConfigSpec.IntValue REQUIRE_OP_LEVEL;
    public static final ModConfigSpec.IntValue LAG_REPORT_DEFAULT_DURATION_SECONDS;
    public static final ModConfigSpec.IntValue LAG_REPORT_MAX_DURATION_SECONDS;
    public static final ModConfigSpec.IntValue LAG_REPORT_DEFAULT_TOP_N;
    public static final ModConfigSpec.IntValue LAG_REPORT_MAX_TOP_N;
    public static final ModConfigSpec.IntValue LAG_CHUNK_SCAN_DEFAULT_RADIUS;
    public static final ModConfigSpec.IntValue LAG_CHUNK_SCAN_MAX_RADIUS;
    public static final ModConfigSpec.IntValue LAG_WATCH_DEFAULT_DURATION_SECONDS;
    public static final ModConfigSpec.IntValue LAG_WATCH_MAX_DURATION_SECONDS;
    public static final ModConfigSpec.IntValue LAG_WATCH_DEFAULT_THRESHOLD_MS;
    public static final ModConfigSpec.IntValue LAG_WATCH_MIN_THRESHOLD_MS;
    public static final ModConfigSpec.IntValue LAG_RING_BUFFER_SIZE_TICKS;
    public static final ModConfigSpec.IntValue LAG_SNAPSHOT_MAX_TYPES;

    // Audit system
    public static final ModConfigSpec.BooleanValue AUDIT_ON_WORLD_LOAD;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> ENABLED_AUDITORS;
    public static final ModConfigSpec.BooleanValue INCLUDE_AUDIT_IN_DUMPS;

    // Recipe progression authoring inputs
    public static final ModConfigSpec.ConfigValue<List<? extends String>> FOUNDATIONAL_ITEMS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> DECLARED_ITEM_TIERS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.comment("Pack Master Configuration").push("general");

        OUTPUT_ROOT = builder
                .comment("Root directory for dump output, relative to game directory")
                .define("output_root", "packmaster_dumps");

        PRETTY_JSON = builder
                .comment("Pretty-print JSON output")
                .define("pretty_json", true);

        INCLUDE_INDEXES = builder
                .comment("Generate index.json files for each dataset")
                .define("include_indexes", true);

        INCLUDE_CHECKSUMS = builder
                .comment("Generate checksums.json for quick diffing")
                .define("include_checksums", true);

        MAX_PARALLELISM = builder
                .comment("Maximum threads for parallel dump operations")
                .defineInRange("max_parallelism",
                        Math.max(1, Runtime.getRuntime().availableProcessors() / 2),
                        1, 64);

        DUMP_ON_WORLD_LOAD = builder
                .comment("Automatically dump all data when a world loads")
                .define("dump_on_world_load", false);

        DURABLE_WRITES = builder
                .comment("Force every dump file to disk as it is written (temp file, fsync, rename). "
                        + "Much slower: about 15 ms per file on some disks. When off, dump files are written "
                        + "without forcing; manifest.json is still forced and written last, and a run without "
                        + "one is ignored, so a crash mid-run never looks like a finished run.")
                .define("durable_writes", false);

        KEEP_RUNS = builder
                .comment("How many complete dump runs to keep per pack. After a successful dump the oldest "
                        + "runs are deleted, and unfinished runs (no manifest, or cancelled) are removed. "
                        + "A run folder containing a .keep file is never deleted. 0 keeps every run.")
                .defineInRange("keep_runs", 3, 0, 1000);

        MIN_FREE_DISK_MB = builder
                .comment("Refuse to start a dump when free disk space is below this many MB or below twice "
                        + "the last complete run's size, whichever is larger. 0 disables the fixed floor.")
                .defineInRange("min_free_disk_mb", 1024, 0, 1_000_000);

        builder.pop();

        builder.comment("Progress shown while a dump or audit runs").push("progress");

        PROGRESS_DISPLAY = builder
                .comment("How the player who started a dump or audit sees its progress: "
                        + "BOSSBAR (only that player sees it), ACTIONBAR, CHAT (every 10%) or NONE. "
                        + "Automatic world-load runs show it to every online operator and the singleplayer host. "
                        + "Console and RCON get chat lines at every 10%, and world-load runs are also logged.")
                .defineEnum("progress_display", ProgressDisplayMode.BOSSBAR);

        PROGRESS_UPDATE_INTERVAL_MS = builder
                .comment("How often the boss bar or action bar refreshes, in milliseconds")
                .defineInRange("progress_update_interval_ms", 250, 50, 5000);

        builder.pop();

        builder.comment("Lag diagnostics settings (requires dev_mode + allow_lag_commands)").push("lag_diagnostics");

        DEV_MODE = builder
                .comment("Enable developer mode (required for lag diagnostics)")
                .define("dev_mode", false);

        ALLOW_LAG_COMMANDS = builder
                .comment("Allow lag diagnostic commands (requires dev_mode)")
                .define("allow_lag_commands", false);

        REQUIRE_OP_LEVEL = builder
                .comment("Minimum operator permission level for lag commands")
                .defineInRange("require_op_level", 2, 0, 4);

        LAG_REPORT_DEFAULT_DURATION_SECONDS = builder
                .comment("Default duration in seconds for lag report")
                .defineInRange("lag_report_default_duration_seconds", 10, 1, 300);

        LAG_REPORT_MAX_DURATION_SECONDS = builder
                .comment("Maximum allowed duration in seconds for lag report")
                .defineInRange("lag_report_max_duration_seconds", 60, 1, 600);

        LAG_REPORT_DEFAULT_TOP_N = builder
                .comment("Default top-N entity/BE types shown in lag report")
                .defineInRange("lag_report_default_top_n", 10, 1, 200);

        LAG_REPORT_MAX_TOP_N = builder
                .comment("Maximum allowed top-N for lag report")
                .defineInRange("lag_report_max_top_n", 50, 1, 500);

        LAG_CHUNK_SCAN_DEFAULT_RADIUS = builder
                .comment("Default chunk scan radius")
                .defineInRange("lag_chunk_scan_default_radius", 6, 1, 32);

        LAG_CHUNK_SCAN_MAX_RADIUS = builder
                .comment("Maximum allowed chunk scan radius")
                .defineInRange("lag_chunk_scan_max_radius", 12, 1, 64);

        LAG_WATCH_DEFAULT_DURATION_SECONDS = builder
                .comment("Default duration in seconds for lag watch")
                .defineInRange("lag_watch_default_duration_seconds", 30, 1, 600);

        LAG_WATCH_MAX_DURATION_SECONDS = builder
                .comment("Maximum allowed duration in seconds for lag watch")
                .defineInRange("lag_watch_max_duration_seconds", 300, 1, 1200);

        LAG_WATCH_DEFAULT_THRESHOLD_MS = builder
                .comment("Default spike threshold in milliseconds for lag watch")
                .defineInRange("lag_watch_default_threshold_ms", 50, 1, 1000);

        LAG_WATCH_MIN_THRESHOLD_MS = builder
                .comment("Minimum allowed spike threshold in milliseconds")
                .defineInRange("lag_watch_min_threshold_ms", 5, 1, 100);

        LAG_RING_BUFFER_SIZE_TICKS = builder
                .comment("Size of the tick-time ring buffer in ticks")
                .defineInRange("lag_ring_buffer_size_ticks", 1200, 100, 12000);

        LAG_SNAPSHOT_MAX_TYPES = builder
                .comment("Maximum number of entity/BE types tracked in snapshots")
                .defineInRange("lag_snapshot_max_types", 200, 10, 1000);

        builder.pop();

        builder.comment("Audit system settings").push("audit");

        AUDIT_ON_WORLD_LOAD = builder
                .comment("Automatically run full audit when a world loads")
                .define("audit_on_world_load", false);

        ENABLED_AUDITORS = builder
                .comment("List of auditor IDs to run (remove an entry to disable that auditor)")
                .defineListAllowEmpty(
                    List.of("enabled_auditors"),
                    () -> List.of("skill_gates", "treasure_bags", "armor_sets",
                                  "item_tags", "tooltip_sync", "legacy_content", "mod_versions"),
                    obj -> obj instanceof String s && !s.isBlank()
                );

        INCLUDE_AUDIT_IN_DUMPS = builder
                .comment("Include audit report in dump output alongside manifest.json")
                .define("include_audit_in_dumps", true);

        builder.pop();

        builder.comment("Recipe graph and progression authoring").push("progression");
        FOUNDATIONAL_ITEMS = builder
                .comment("Items treated as explicit progression starting points (resource locations). "
                        + "Fluids use a fluid: prefix, e.g. fluid:minecraft:water.")
                .defineListAllowEmpty(List.of("foundational_items"), () -> List.of(), obj -> obj instanceof String s && s.matches("(fluid:)?[a-z0-9_.-]+:[a-z0-9_./-]+"));
        DECLARED_ITEM_TIERS = builder
                .comment("Explicit item tier overrides as item_id=tier_index (0-based). These override inferred tiers.")
                .defineListAllowEmpty(List.of("declared_item_tiers"), () -> List.of(), obj -> obj instanceof String s && s.matches("(fluid:)?[a-z0-9_.-]+:[a-z0-9_./-]+=[0-9]+"));
        builder.pop();

        SPEC = builder.build();
    }
}
