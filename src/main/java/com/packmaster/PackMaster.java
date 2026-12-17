package com.packmaster;

import com.packmaster.common.analysis.GameDataIndex;
import com.packmaster.common.config.PackMasterConfig;
import com.packmaster.forge.command.PackMasterCommands;
import com.packmaster.forge.event.ReloadHandler;
import com.packmaster.forge.event.ServerLifecycleHandler;
import com.packmaster.forge.event.TickEventHandler;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(PackMaster.MOD_ID)
public class PackMaster {
    public static final String MOD_ID = "packmaster";
    public static final String MOD_NAME = "Pack Master";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public PackMaster(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, PackMasterConfig.SPEC);
        modBus.addListener(this::onConfigLoad);
        modBus.addListener(this::onConfigReload);

        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.register(new ServerLifecycleHandler());
        NeoForge.EVENT_BUS.register(new TickEventHandler());
        NeoForge.EVENT_BUS.register(new ReloadHandler());

        LOGGER.info("Pack Master initialized for NeoForge 1.21.1");
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        PackMasterCommands.register(event.getDispatcher(), event.getBuildContext());
    }

    private void onConfigLoad(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() != PackMasterConfig.SPEC) return;
        LOGGER.debug("Pack Master config loaded");
    }

    private void onConfigReload(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != PackMasterConfig.SPEC) return;
        LOGGER.info("Pack Master config reloaded — invalidating caches");
        GameDataIndex.invalidate();
        LOGGER.info("Lag ring-buffer changes take effect on next server restart");
    }
}
