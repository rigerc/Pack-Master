package com.packmaster.forge.event;

import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.common.lag.LagSessionManager;
import com.packmaster.forge.progress.ProgressDisplays;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Refreshes dump and audit progress displays, and collects tick timings for the optional lag diagnostics. */
public class TickEventHandler {
    @SubscribeEvent
    public void onServerTickPre(ServerTickEvent.Pre event) {
        if (!enabled()) return;
        LagSessionManager manager = LagSessionManager.getInstance();
        if (manager != null) manager.onServerTickStart();
    }

    @SubscribeEvent
    public void onServerTickPost(ServerTickEvent.Post event) {
        ProgressDisplays.tick(event.getServer());
        if (!enabled()) return;
        LagSessionManager manager = LagSessionManager.getInstance();
        if (manager != null) manager.onServerTickEnd(event.getServer());
    }

    private static boolean enabled() {
        return PackMasterConfig.DEV_MODE.get() && PackMasterConfig.ALLOW_LAG_COMMANDS.get();
    }
}
