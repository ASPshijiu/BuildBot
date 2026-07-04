package com.buildbot;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BuildBotMod implements ModInitializer {
    public static final String MOD_ID = "buildbot";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("[BuildBot] Initializing.");
        com.buildbot.config.BuildBotConfig.load();
        com.buildbot.command.BuildBotCommands.register();
    }
}
