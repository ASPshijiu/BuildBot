package com.buildbot.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * 按键绑定：B 键（默认）打开 BuildBot 面板。可在控制设置里改键。
 *
 * <p>26.1：Fabric API 把 keybinding 改名为 keymapping；MC 的 {@link KeyMapping}
 * 构造第三参是 {@link KeyMapping.Category}（非 String）。
 */
public class BuildBotKeyBindings {
    public static KeyMapping OPEN_PANEL;

    public static void register() {
        OPEN_PANEL = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.buildbot.open",
                GLFW.GLFW_KEY_B,
                KeyMapping.Category.MISC
        ));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (OPEN_PANEL.consumeClick()) {
                Minecraft.getInstance().setScreen(new com.buildbot.ui.BuildBotScreen());
            }
        });
    }
}
