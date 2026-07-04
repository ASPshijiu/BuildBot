package com.buildbot.command;

import com.buildbot.build.BuildEngine;
import com.buildbot.build.BuildTask;
import com.buildbot.blueprint.Blueprint;
import com.buildbot.blueprint.NbtBlueprintParser;
import com.buildbot.build.BuildEngine;
import com.buildbot.config.BuildBotConfig;
import com.buildbot.build.BuildTask;
import com.buildbot.build.SubstitutionRules;
import com.buildbot.material.ChestScanner;
import com.buildbot.material.MaterialGatherer;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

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

    /**
     * 从 config/buildbot/test.litematica 加载蓝图到指定原点。GUI 文件模式兜底用。
     * @return 解析成功返回 Blueprint；文件不存在或解析失败返回 null
     */
    public static Blueprint loadTestBlueprint(net.minecraft.server.level.ServerLevel level, BlockPos origin) {
        Path file = Paths.get("config", "buildbot", "test.litematica");
        if (!Files.exists(file)) return null;
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            Blueprint bp = NbtBlueprintParser.parse(root, origin, "test");
            loadedBlueprint = bp;
            return bp;
        } catch (Exception e) {
            com.buildbot.BuildBotMod.LOGGER.warn("[BuildBot] loadTestBlueprint failed", e);
            return null;
        }
    }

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
                    .then(literal("selftest").executes(c -> doSelftest(c)))
                    .then(literal("scan").executes(c -> doScan(c)))
                    .then(literal("autotest").executes(c -> doAutoTest(c))));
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

    /**
     * /buildbot autotest：全自动一键验证建造流水线。
     * 在玩家身旁放一个装 16 石头的箱子 -> 加载 test.litematica -> 扫描 -> 取材 -> 建造。
     * 每步结果输出到聊天，无需 GUI/手动准备。
     */
    /**
     * 自动建造全流程（GUI Auto Build 按钮和 /buildbot autotest 共用）。
     * 必须在服务端线程调用（BlockEntity 访问 + setBlock 需服务端）。
     *
     * @param level      服务端 level
     * @param playerPos  玩家位置（箱子放东1，平台建东3）
     * @param logger     每步进度回调（GUI 用它更新 message，命令用它发聊天）
     * @return 最终状态消息
     */
    public static String runAutoBuild(ServerLevel level, BlockPos playerPos,
                                      java.util.function.Consumer<String> logger) {
        BlockPos origin = playerPos.east(3);
        BlockPos chestPos = playerPos.east(1);

        // 1. 放箱子 + 塞石头
        level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
        BlockEntity be = level.getBlockEntity(chestPos);
        if (!(be instanceof Container chest)) {
            return "FAIL: chest not a Container";
        }
        for (int i = 0; i < chest.getContainerSize() && i < 16; i++) {
            chest.setItem(i, new ItemStack(Items.STONE, 64));
        }
        if (be instanceof net.minecraft.world.level.block.entity.BaseContainerBlockEntity bcb) bcb.setChanged();
        logger.accept("1/5 Placed chest @ " + chestPos);

        // 2. 加载 test.litematica
        Path file = Paths.get("config", "buildbot", "test.litematica");
        if (!Files.exists(file)) return "2/5 FAIL: test.litematica not found at " + file;
        Blueprint bp;
        try {
            CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            bp = NbtBlueprintParser.parse(root, origin, "test");
        } catch (Exception e) {
            return "2/5 FAIL parse: " + e.getMessage();
        }
        loadedBlueprint = bp;
        logger.accept("2/5 Loaded " + bp.placements().size() + " blocks @ " + origin);

        // 3. 扫描箱子
        java.util.List<ChestScanner.ChestInfo> chests = ChestScanner.scan(level, chestPos, 8, java.util.Set.of());
        logger.accept("3/5 Scanned " + chests.size() + " chests");
        if (chests.isEmpty()) return "3/5 FAIL: no chests scanned";

        // 4. 取材
        MaterialGatherer.GatherResult result = new MaterialGatherer().gather(level, bp, chests);
        if (result.hasShortfall()) return "4/5 FAIL shortfall: " + result.shortfalls();
        logger.accept("4/5 Gathered OK");

        // 5. 建造
        BuildTask task = new BuildTask(bp, result.pool(), SubstitutionRules.defaults());
        BuildEngine.INSTANCE.start(task);
        logger.accept("5/5 Build started (" + task.total() + " blocks)");
        return "Build started: " + task.total() + " blocks east of you";
    }

    /** /buildbot scan：从玩家位置扫描半径内的箱子，报告数量和坐标。诊断 GUI 扫不到箱子的问题。 */
    private static int doScan(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        ServerLevel level = src.getLevel();
        if (level == null || src.getEntity() == null) { feedback(c, "需要在世界里"); return 0; }
        BlockPos center = src.getEntity().blockPosition();
        int radius = BuildBotConfig.get().scanRadius();
        var chests = ChestScanner.scan(level, center, radius, BuildBotConfig.get().excludedChests());
        feedback(c, "从 " + center + " 半径 " + radius + " 扫到 " + chests.size() + " 个非空箱子");
        for (int i = 0; i < Math.min(chests.size(), 5); i++) {
            feedback(c, "  箱子[" + i + "] @ " + chests.get(i).pos());
        }
        return 1;
    }

    private static int doAutoTest(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        ServerLevel level = src.getLevel();
        if (level == null) { feedback(c, "autotest needs a server level"); return 0; }
        if (src.getEntity() == null) { feedback(c, "autotest needs a player entity"); return 0; }
        BlockPos playerPos = src.getEntity().blockPosition();
        String result = runAutoBuild(level, playerPos, msg -> feedback(c, msg));
        feedback(c, result);
        return 1;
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
