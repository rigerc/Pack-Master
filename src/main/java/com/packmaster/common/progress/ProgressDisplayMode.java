package com.packmaster.common.progress;

/**
 * How a player who starts a dump or audit sees its progress; automatic world-load runs
 * use it for every online operator. Console and RCON always get chat lines.
 */
public enum ProgressDisplayMode {
    /** A boss bar at the top of the screen, visible only to the player(s) it is for. */
    BOSSBAR,
    /** A line above the hotbar. */
    ACTIONBAR,
    /** A chat message at every 10%. */
    CHAT,
    /** Only the start and finish messages. */
    NONE
}
