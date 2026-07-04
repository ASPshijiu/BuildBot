package com.buildbot.client;

import com.buildbot.build.BuildEngine;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/**
 * 客户端入口：注册按键绑定 + 把 BuildEngine 挂到 integrated server 的 tick 上。
 *
 * <p>单人世界：ServerTickEvents.END_SERVER_TICK 在 integrated server 上触发（同 JVM），
 * 用于驱动 BuildEngine 的限速状态机。
 */
public class ClientInit implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BuildBotKeyBindings.register();
        ServerTickEvents.END_SERVER_TICK.register(server -> BuildEngine.INSTANCE.tick());
    }
}
