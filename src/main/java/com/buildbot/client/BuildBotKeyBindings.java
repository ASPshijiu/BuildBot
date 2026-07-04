package com.buildbot.client;

import com.buildbot.BuildBotMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

/**
 * 按键检测：B 键打开 BuildBot 面板。
 *
 * <p>注意：这里直接用 GLFW 检测按键，而非 Fabric 的 KeyMappingHelper。
 * 原因：26.1 的 fabric-api 是 fat jar，Loom 编译期不解包内嵌的
 * fabric-key-mapping-api 子 jar，导致 KeyMappingHelper 在编译 classpath 不可见
 * （运行时正常）。为避免编译问题，首版用 GLFW 边沿检测。
 *
 * <p>副作用：按键不可在控制设置里改、不经过 MC 的按键消费链。
 * 后续若 Loom 修复 fat-jar 编译期可见性，可换回 KeyMappingHelper。
 */
public class BuildBotKeyBindings {

    private static boolean wasBDown = false;
    private static final int KEY_B = GLFW.GLFW_KEY_B;

    public static void register() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Screen 已打开时不重复触发（避免循环）
            if (client.screen != null) {
                wasBDown = true;  // 防止关 Screen 时立刻重开
                return;
            }
            long window = client.getWindow().handle();
            boolean bDown = GLFW.glfwGetKey(window, KEY_B) == GLFW.GLFW_PRESS;
            // 边沿检测：仅在上抬→按下瞬间触发
            if (bDown && !wasBDown) {
                BuildBotMod.LOGGER.info("[BuildBot] B pressed (GLFW), opening BuildBotScreen");
                client.setScreen(new com.buildbot.ui.BuildBotScreen());
            }
            wasBDown = bDown;
        });
    }
}
