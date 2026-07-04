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
import net.minecraft.client.input.MouseButtonEvent;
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
    public boolean mouseClicked(MouseButtonEvent event, boolean inside) {
        double x = event.x();
        double y = event.y();
        com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] mouseClicked at ({},{})", x, y);
        // 26.1 的事件路由（super.mouseClicked → getChildAt → 子组件.mouseClicked）
        // 实测不稳定：第一个按钮能触发，后续按钮即使坐标在 bounds 内也不触发 onPress。
        // 这里自己遍历 renderables 做命中检测，直接调用按钮，绕开默认路由。
        if (event.button() != 0) return false;  // 只处理左键
        for (net.minecraft.client.gui.components.events.GuiEventListener child : this.children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget w) {
                if (w.isMouseOver(x, y)) {
                    com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] hit widget at ({},{})", w.getX(), w.getY());
                    // 直接调 AbstractWidget 的 mouseClicked（强制 inside=true）
                    if (w.mouseClicked(event, true)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = 40;

        // 加载蓝图：当前投影（Litematica）或已用命令加载的文件蓝图
        addRenderableWidget(Button.builder(
                Component.literal("加载蓝图"),
                b -> loadFromProjection())
                .bounds(cx - 130, y, 260, 20).build());
        y += 28;

        // 扫描身边箱子（从玩家真实箱子里取材，不凭空产生）
        addRenderableWidget(Button.builder(
                Component.literal("扫描箱子"),
                b -> scanChests())
                .bounds(cx - 130, y, 260, 20).build());
        y += 28;

        // 开始建造 / 暂停
        addRenderableWidget(Button.builder(
                Component.literal("开始建造"),
                b -> startBuild())
                .bounds(cx - 130, y, 120, 20).build());
        addRenderableWidget(Button.builder(
                Component.literal("暂停"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().pause(); })
                .bounds(cx + 10, y, 120, 20).build());
        y += 24;
        // 恢复 / 取消
        addRenderableWidget(Button.builder(
                Component.literal("恢复"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().resume(); })
                .bounds(cx - 130, y, 120, 20).build());
        addRenderableWidget(Button.builder(
                Component.literal("取消"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().cancel(); })
                .bounds(cx + 10, y, 120, 20).build());
    }

    private void loadFromProjection() {
        com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] loadFromProjection clicked");
        Minecraft mc = Minecraft.getInstance();
        // 优先 Litematica 投影（真实使用场景）
        try {
            List<Blueprint> bps = LitematicaAdapter.readActivePlacements();
            if (!bps.isEmpty()) {
                blueprint = bps.get(0);
                message = "已加载投影：" + blueprint.name() + "（"
                        + blueprint.placements().size() + " 个方块）";
                com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] blueprint set from projection");
                return;
            }
        } catch (LitematicaAdapter.LitematicaUnavailableException e) {
            com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] litematica unavailable, try file mode");
        }
        // 文件模式：优先用已命令加载的蓝图；没有则自动用玩家前方位置加载 test.litematica（demo）
        Blueprint fileLoaded = com.buildbot.command.BuildBotCommands.getLoadedBlueprint();
        if (fileLoaded != null) {
            blueprint = fileLoaded;
            message = "已加载文件：" + blueprint.name() + "（"
                    + blueprint.placements().size() + " 个方块 @ " + blueprint.origin() + "）";
            com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] blueprint set from file");
            return;
        }
        // demo 兜底：玩家前方自动加载 test.litematica（无需手动输坐标）
        if (mc.player == null) { message = "无玩家"; return; }
        BlockPos origin = mc.player.blockPosition().east(3);
        var server = mc.getSingleplayerServer();
        if (server == null) { message = "仅单人世界"; return; }
        server.execute(() -> {
            blueprint = com.buildbot.command.BuildBotCommands.loadTestBlueprint(server.overworld(), origin);
            message = blueprint != null
                    ? "已加载测试蓝图：" + blueprint.placements().size() + " 个方块 @ " + origin
                    : "未找到 test.litematica（放入 config/buildbot/）";
            com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] auto-load test blueprint: {}", blueprint != null);
        });
    }

    private void scanChests() {
        com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] scanChests clicked");
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        BlockPos center = mc.player.blockPosition();
        var server = mc.getSingleplayerServer();
        if (server == null) {
            message = "仅支持单人世界";
            return;
        }
        // 投递到服务端线程执行：BlockEntity 在服务端线程访问才安全/完整
        server.execute(() -> {
            var level = server.overworld();
            scannedChests = ChestScanner.scan(level, center,
                    BuildBotConfig.get().scanRadius(), BuildBotConfig.get().excludedChests());
            message = "扫描到 " + scannedChests.size() + " 个箱子";
            com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] scanned {} chests from {} (server thread)",
                    scannedChests.size(), center);
        });
    }

    private void startBuild() {
        com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] startBuild clicked, blueprint={}, chests={}", blueprint, scannedChests.size());
        if (blueprint == null) { message = "请先加载蓝图"; return; }
        if (scannedChests.isEmpty()) { message = "请先扫描箱子"; return; }
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (server == null) return;

        // 投递到服务端线程执行 gather + start（和 autotest 同路径）
        server.execute(() -> {
            var level = server.overworld();
            MaterialGatherer gatherer = new MaterialGatherer();
            MaterialGatherer.GatherResult result = gatherer.gather(level, blueprint, scannedChests);
            com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] gather shortfall={}", result.hasShortfall());
            if (result.hasShortfall()) {
                message = "材料不足：缺 " + result.shortfalls().size() + " 种";
                return;
            }
            BuildTask task = new BuildTask(blueprint, result.pool(), SubstitutionRules.defaults());
            BuildEngine.INSTANCE.start(task);
            message = "建造已开始";
            com.buildbot.BuildBotMod.LOGGER.info("[BuildBot] build started total={}", task.total());
        });
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // 半透明黑色面板背景（替代默认的透明背景，让面板可见）
        graphics.fill(10, 10, this.width - 10, this.height - 10, 0x80000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // 关键：必须先调 super，让默认实现遍历 renderables 渲染按钮（addRenderableWidget 加的）
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        // 标题
        graphics.centeredText(this.font, this.title, this.width / 2, 20, 0xFFFFFF);

        // 状态信息（画在按钮下方）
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
