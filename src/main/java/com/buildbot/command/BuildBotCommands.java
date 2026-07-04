package com.buildbot.command;

import com.buildbot.build.BuildEngine;
import com.buildbot.build.BuildTask;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import static net.minecraft.commands.Commands.literal;

/**
 * 命令后备：/buildbot pause|resume|cancel|status。
 *
 * <p>GUI 之外的操作入口。单人世界命令在 integrated server 同 JVM 执行，
 * 可直接访问 BuildEngine.INSTANCE 的客户端状态。
 *
 * <p>26.1： brigadier API（literal/CommandRegistrationCallback）签名稳定，
 * 仅 Mojang 包名调整（commands → net.minecraft.commands）。
 */
public class BuildBotCommands {

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> {
            dispatcher.register(literal("buildbot")
                    .then(literal("pause").executes(c -> {
                        BuildTask t = BuildEngine.INSTANCE.currentTask();
                        if (t != null) {
                            t.pause();
                            feedback(c, "Build paused");
                        } else {
                            feedback(c, "No active build");
                        }
                        return 1;
                    }))
                    .then(literal("resume").executes(c -> {
                        BuildTask t = BuildEngine.INSTANCE.currentTask();
                        if (t != null) {
                            t.resume();
                            feedback(c, "Build resumed");
                        } else {
                            feedback(c, "No active build");
                        }
                        return 1;
                    }))
                    .then(literal("cancel").executes(c -> {
                        BuildTask t = BuildEngine.INSTANCE.currentTask();
                        if (t != null) {
                            t.cancel();
                            feedback(c, "Build cancelled");
                        } else {
                            feedback(c, "No active build");
                        }
                        return 1;
                    }))
                    .then(literal("status").executes(c -> {
                        BuildTask t = BuildEngine.INSTANCE.currentTask();
                        if (t == null) {
                            feedback(c, "No build loaded");
                        } else {
                            feedback(c, "Status: " + t.status()
                                    + " " + t.cursor() + "/" + t.total()
                                    + " (" + t.blueprint().name() + ")");
                        }
                        return 1;
                    })));
        });
    }

    private static void feedback(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
    }
}
