package com.buildbot.ui;

import com.buildbot.build.BuildEngine;
import com.buildbot.build.BuildTask;
import com.buildbot.build.SubstitutionRules;
import com.buildbot.blueprint.Blueprint;
import com.buildbot.blueprint.LitematicaAdapter;
import com.buildbot.config.BuildBotConfig;
import com.buildbot.material.ChestScanner;
import com.buildbot.material.MaterialGatherer;
import com.buildbot.material.MaterialPool;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * BuildBot 主 GUI 面板。按 B 键打开（{@link com.buildbot.client.BuildBotKeyBindings}）。
 *
 * <p>26.1 GUI 模型：override {@link #extractRenderState(GuiGraphicsExtractor, int, int, float)}
 * 画文字；用 {@link #addRenderableWidget} 添加 Button。{@code GuiGraphicsExtractor.text(...)}
 * 画文字，{@code .fill(...)} 画矩形。
 *
 * <p>流程：选蓝图来源 -> 扫描箱子 -> 开始建造。每步把状态写到 {@link #message} 供渲染。
 */
public class BuildBotScreen extends Screen {
    private Blueprint blueprint = null;
    private List<ChestScanner.ChestInfo> scannedChests = new ArrayList<>();
    private String message = "";

    public BuildBotScreen() {
        super(Component.translatable("gui.buildbot.title"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = 50;

        // 蓝图来源：当前投影
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.source.projection"),
                b -> loadFromProjection())
                .bounds(cx - 130, y, 120, 20).build());
        // 蓝图来源：文件（首版占位提示）
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.source.file"),
                b -> message = "File picker TBD: drop .litematica in config/ then use /buildbot load <name>")
                .bounds(cx + 10, y, 120, 20).build());
        y += 28;

        // 扫描箱子
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.scan"),
                b -> scanChests())
                .bounds(cx - 130, y, 260, 20).build());
        y += 28;

        // 开始 / 暂停 / 恢复 / 取消
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.start"),
                b -> startBuild())
                .bounds(cx - 130, y, 120, 20).build());
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.pause"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().pause(); })
                .bounds(cx + 10, y, 120, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.resume"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().resume(); })
                .bounds(cx - 130, y, 120, 20).build());
        addRenderableWidget(Button.builder(
                Component.translatable("gui.buildbot.cancel"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().cancel(); })
                .bounds(cx + 10, y, 120, 20).build());
    }

    private void loadFromProjection() {
        // 优先 Litematica 投影；不可用则回退到命令 /buildbot load 加载的蓝图
        try {
            List<Blueprint> bps = LitematicaAdapter.readActivePlacements();
            if (!bps.isEmpty()) {
                blueprint = bps.get(0);
                message = "Loaded (projection): " + blueprint.name() + " ("
                        + blueprint.placements().size() + " blocks)";
                return;
            }
            message = "No active Litematica projection.";
        } catch (LitematicaAdapter.LitematicaUnavailableException e) {
            // Litematica 不可用，尝试文件模式
        }
        Blueprint fileLoaded = com.buildbot.command.BuildBotCommands.getLoadedBlueprint();
        if (fileLoaded != null) {
            blueprint = fileLoaded;
            message = "Loaded (file): " + blueprint.name() + " ("
                    + blueprint.placements().size() + " blocks @ " + blueprint.origin() + ")";
        } else {
            message = "No blueprint. Load via Litematica or /buildbot load <name> <x y z>";
        }
    }

    private void scanChests() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        BlockPos center = mc.player.blockPosition();
        scannedChests = ChestScanner.scan(mc.level, center,
                BuildBotConfig.get().scanRadius(), BuildBotConfig.get().excludedChests());
        message = "Scanned " + scannedChests.size() + " chests.";
    }

    private void startBuild() {
        if (blueprint == null) { message = "Load a blueprint first."; return; }
        if (scannedChests.isEmpty()) { message = "Scan chests first."; return; }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        MaterialGatherer gatherer = new MaterialGatherer();
        MaterialGatherer.GatherResult result = gatherer.gather(mc.level, blueprint, scannedChests);
        if (result.hasShortfall()) {
            message = "Shortfall: " + result.shortfalls().size() + " item types missing";
            return;
        }
        BuildTask task = new BuildTask(blueprint, result.pool(), SubstitutionRules.defaults());
        BuildEngine.INSTANCE.start(task);
        message = "Build started.";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // 半透明背景面板
        graphics.fill(10, 10, this.width - 10, this.height - 10, 0x80000000);
        // 标题
        graphics.centeredText(this.font, this.title, this.width / 2, 20, 0xFFFFFF);

        // 状态信息
        int y = 170;
        if (blueprint != null) {
            graphics.text(this.font,
                    Component.literal("Blueprint: " + blueprint.name() + " @ " + blueprint.origin()),
                    20, y, 0xAAFFAA);
            y += 12;
        }
        if (!scannedChests.isEmpty()) {
            graphics.text(this.font,
                    Component.literal("Chests: " + scannedChests.size()),
                    20, y, 0xAAAAFF);
            y += 12;
        }
        BuildTask t = BuildEngine.INSTANCE.currentTask();
        if (t != null) {
            graphics.text(this.font,
                    Component.literal("Status: " + t.status() + " " + t.cursor() + "/" + t.total()),
                    20, y, 0xFFFFAA);
            y += 12;
        }
        if (!message.isEmpty()) {
            graphics.text(this.font, Component.literal(message), 20, y, 0xFFAAAA);
        }
    }
}
