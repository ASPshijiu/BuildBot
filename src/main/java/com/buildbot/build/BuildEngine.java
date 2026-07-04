package com.buildbot.build;

import com.buildbot.blueprint.BlockPlacement;
import com.buildbot.config.BuildBotConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * 建造引擎：tick 驱动的限速状态机。
 *
 * <p>每 tick 处理 {@code config.blocksPerTick} 个 placement。单例——同一时刻只有一个
 * 活动任务（首版不支持并行）。
 *
 * <p>单人世界：通过 {@link Minecraft#getSingleplayerServer()} 拿 integrated server，
 * 在其 {@code overworld()}（或当前维度）上操作方块。
 *
 * <p>每个 placement 处理：材料匹配（含等价替代）-> 清理原位 -> 放置 -> 推进 cursor。
 */
public class BuildEngine {
    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/Engine");
    public static final BuildEngine INSTANCE = new BuildEngine();

    private BuildTask task = null;

    public boolean isBusy() {
        return task != null && task.status() == BuildTask.Status.RUNNING;
    }

    public BuildTask currentTask() { return task; }

    public void start(BuildTask t) {
        if (task != null && task.status() == BuildTask.Status.RUNNING) {
            LOGGER.warn("A build is already running; ignore new start.");
            return;
        }
        task = t;
        t.start();
        LOGGER.info("Build started: {} ({} blocks)", t.blueprint().name(), t.total());
    }

    /**
     * 由 ServerTickEvents.END_SERVER_TICK 每 tick 调用。
     * 单人 integrated server 同 JVM，该事件会触发。
     */
    public void tick() {
        if (task == null) return;
        if (task.status() != BuildTask.Status.RUNNING) return;

        IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return;
        Level level = server.overworld();
        if (level == null) return;

        int budget = BuildBotConfig.get().blocksPerTick();
        for (int i = 0; i < budget && task.status() == BuildTask.Status.RUNNING; i++) {
            if (task.cursor() >= task.total()) {
                task.markDone();
                LOGGER.info("Build complete: {}", task.blueprint().name());
                return;
            }
            BlockPlacement p = task.placementAt(task.cursor());
            placeOne(level, p, task);
            task.advanceCursor();
        }
    }

    private void placeOne(Level level, BlockPlacement p, BuildTask task) {
        // 1. 材料匹配：优先精确，其次等价替代
        Item needed = p.target().getBlock().asItem();
        if (!task.poolRef().consume(needed, 1)) {
            Optional<Item> sub = findSubstitute(task, needed);
            if (sub.isEmpty()) {
                task.markFailed("Out of material " + idOf(needed)
                        + " at " + p.worldPos() + " (cursor " + task.cursor() + ")");
                return;
            }
            task.poolRef().consume(sub.get(), 1);
        }

        // 2. 清理原位
        BlockState cur = level.getBlockState(p.worldPos());
        if (cur.equals(p.target())) {
            return; // 已对，跳过
        }
        boolean clearExisting = BuildBotConfig.get().clearExisting();
        if (!cur.isAir() && !cur.canBeReplaced()) {
            if (!clearExisting) {
                task.recordProblem("Skipped (would break existing) at " + p.worldPos());
                return;
            }
            // destroyBlock(pos, dropBlock, entity, flags) —— 掉落物正常生成
            level.destroyBlock(p.worldPos(), true, null, Block.UPDATE_ALL);
        }

        // 3. 放置
        boolean ok = level.setBlock(p.worldPos(), p.target(), Block.UPDATE_ALL);
        if (!ok) {
            task.recordProblem("setBlock failed at " + p.worldPos());
        }
    }

    private Optional<Item> findSubstitute(BuildTask task, Item needed) {
        if (!BuildBotConfig.get().allowSubstitution()) return Optional.empty();
        String neededId = idOf(needed);
        for (Item candidate : task.poolRef().snapshot().keySet()) {
            String candId = idOf(candidate);
            if (task.rulesRef().areEquivalent(neededId, candId)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static String idOf(Item item) {
        Identifier id = BuiltInRegistries.ITEM.getKey(item);
        return id == null ? "unknown" : id.toString();
    }
}
