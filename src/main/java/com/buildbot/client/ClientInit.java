package com.buildbot.client;

import com.buildbot.build.BuildEngine;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/**
 * 客户端入口：注册按键绑定 + 把 BuildEngine 挂到 integrated server 的 tick 上。
 */
public class ClientInit implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BuildBotKeyBindings.register();
        ServerTickEvents.END_SERVER_TICK.register(server -> BuildEngine.INSTANCE.tick());
    }
}
