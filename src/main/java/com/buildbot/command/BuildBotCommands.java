package com.buildbot.command;

import com.buildbot.build.BuildEngine;
import com.buildbot.build.BuildTask;
import com.buildbot.blueprint.Blueprint;
import com.buildbot.blueprint.NbtBlueprintParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * 命令后备：/buildbot load|pause|resume|cancel|status。
 *
 * <p>GUI 之外的操作入口。单人世界命令在 integrated server 同 JVM 执行，
 * 可直接访问 BuildEngine.INSTANCE 的客户端状态。
 *
 * <p>{@code load} 从 {@code config/buildbot/<name>.litematica} 读蓝图文件，
 * 用指定原点坐标解析后装载（不立即开始建造，需再调 start 或在 GUI 里 Start）。
 * 这是文件模式的入口，用于绕过 Litematica 运行时 API（见计划任务 5/15）。
 */
public class BuildBotCommands {

    private static Blueprint loadedBlueprint = null;

    public static Blueprint getLoadedBlueprint() { return loadedBlueprint; }
    public static void clearLoadedBlueprint() { loadedBlueprint = null; }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> {
            dispatcher.register(literal("buildbot")
                    .then(literal("load")
                            .then(argument("name", StringArgumentType.string())
                                    .then(argument("origin", BlockPosArgument.blockPos())
                                            .executes(c -> doLoad(c)))))
                    .then(literal("start").executes(c -> {
                        if (loadedBlueprint == null) {
                            feedback(c, "No blueprint loaded; use /buildbot load <name> <x y z> first");
                            return 0;
                        }
                        feedback(c, "Use the GUI (B key) -> Scan Chests -> Start, "
                                + "or extend this command to gather+start");
                        return 1;
                    }))
                    .then(literal("pause").executes(c -> withTask(c, BuildTask::pause, "Build paused")))
                    .then(literal("resume").executes(c -> withTask(c, BuildTask::resume, "Build resumed")))
                    .then(literal("cancel").executes(c -> withTask(c, BuildTask::cancel, "Build cancelled")))
                    .then(literal("status").executes(c -> {
                        BuildTask t = BuildEngine.INSTANCE.currentTask();
                        if (t == null) {
                            feedback(c, loadedBlueprint == null
                                    ? "No build loaded"
                                    : "Loaded: " + loadedBlueprint.name()
                                    + " (" + loadedBlueprint.placements().size() + " blocks). Use GUI to start.");
                        } else {
                            feedback(c, "Status: " + t.status()
                                    + " " + t.cursor() + "/" + t.total()
                                    + " (" + t.blueprint().name() + ")");
                        }
                        return 1;
                    }))
                    .then(literal("selftest").executes(c -> doSelftest(c))));
        });
    }

    /** /buildbot load <name> <x y z>：从文件读蓝图，解析后暂存。 */
    private static int doLoad(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        BlockPos origin;
        try {
            origin = BlockPosArgument.getBlockPos(c, "origin");
        } catch (Exception e) {
            feedback(c, "Invalid origin position: " + e.getMessage());
            return 0;
        }
        Path file = Paths.get("config", "buildbot", name.endsWith(".litematica") ? name : name + ".litematica");
        if (!Files.exists(file)) {
            feedback(c, "File not found: " + file + " (drop a .litematica into config/buildbot/)");
            return 0;
        }
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            loadedBlueprint = NbtBlueprintParser.parse(root, origin, name);
            feedback(c, "Loaded: " + loadedBlueprint.name()
                    + " (" + loadedBlueprint.placements().size() + " blocks @ " + origin + ")");
            return 1;
        } catch (Exception e) {
            feedback(c, "Failed to parse " + name + ": " + e.getMessage());
            return 0;
        }
    }

    /**
     * /buildbot selftest：解析 config/buildbot/test.litematica，以玩家当前位置为原点，
     * 报告解析出的方块数 + 前几个方块坐标。验证 NBT 解析链路，不涉及箱子/建造。
     */
    private static int doSelftest(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        Path file = Paths.get("config", "buildbot", "test.litematica");
        if (!Files.exists(file)) {
            feedback(c, "test.litematica not found at " + file);
            return 0;
        }
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            BlockPos origin = src.getEntity() != null
                    ? src.getEntity().blockPosition()
                    : new BlockPos(0, 64, 0);
            Blueprint bp = NbtBlueprintParser.parse(root, origin, "selftest");
            int n = bp.placements().size();
            feedback(c, "Parsed OK: " + n + " blocks @ origin " + origin);
            if (n > 0) {
                var p0 = bp.placements().get(0);
                feedback(c, "First block: " + p0.target().getBlock()
                        + " @ " + p0.worldPos());
                if (n > 1) {
                    var pLast = bp.placements().get(n - 1);
                    feedback(c, "Last block: " + pLast.target().getBlock()
                            + " @ " + pLast.worldPos());
                }
                feedback(c, "Material reqs: " + bp.materialRequirements());
            }
            return 1;
        } catch (Exception e) {
            feedback(c, "selftest FAILED: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return 0;
        }
    }

    private static int withTask(CommandContext<CommandSourceStack> c,
                                java.util.function.Consumer<BuildTask> action, String msg) {
        BuildTask t = BuildEngine.INSTANCE.currentTask();
        if (t == null) {
            feedback(c, "No active build");
        } else {
            action.accept(t);
            feedback(c, msg);
        }
        return 1;
    }

    private static void feedback(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal(msg), false);
    }
}
