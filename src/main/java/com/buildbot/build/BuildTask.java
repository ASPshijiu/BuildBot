package com.buildbot.build;

import com.buildbot.blueprint.BlockPlacement;
import com.buildbot.blueprint.Blueprint;
import com.buildbot.material.MaterialPool;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 一次建造任务的运行时状态。
 *
 * <p>cursor 推进；status 流转（IDLE->RUNNING->PAUSED/DONE/FAILED）；problems 记录异常。
 * 持有一个 {@link MaterialPool}（虚拟材料池，无实体 bot 的核心抽象）和替代规则。
 *
 * <p>构造时对 placements 按 (y 升序, x, z) 排序——从下往上建，避免悬浮方块掉落、
 * 避免遮挡后续操作。多 sub-region 合并后统一排序。
 */
public class BuildTask {
    public enum Status { IDLE, RUNNING, PAUSED, DONE, FAILED }

    private final Blueprint blueprint;
    private final MaterialPool<Item> pool;
    private final SubstitutionRules rules;
    private final List<BlockPlacement> sortedPlacements;
    private int cursor = 0;
    private Status status = Status.IDLE;
    private final List<String> problems = new ArrayList<>();

    public BuildTask(Blueprint blueprint, MaterialPool<Item> pool, SubstitutionRules rules) {
        this.sortedPlacements = blueprint.placements().stream()
                .sorted(Comparator
                        .comparingInt((BlockPlacement p) -> p.worldPos().getY())
                        .thenComparingInt(p -> p.worldPos().getX())
                        .thenComparingInt(p -> p.worldPos().getZ()))
                .toList();
        this.blueprint = new SortedBlueprint(blueprint.name(), blueprint.origin(), sortedPlacements);
        this.pool = pool;
        this.rules = rules;
    }

    public Blueprint blueprint() { return blueprint; }
    public int cursor() { return cursor; }
    public int total() { return sortedPlacements.size(); }
    public Status status() { return status; }
    public List<String> problems() { return problems; }

    public void start() { status = Status.RUNNING; }
    public void pause() { if (status == Status.RUNNING) status = Status.PAUSED; }
    public void resume() { if (status == Status.PAUSED) status = Status.RUNNING; }
    public void cancel() { status = Status.FAILED; }

    void markDone() { status = Status.DONE; }
    void markFailed(String reason) { status = Status.FAILED; problems.add(reason); }
    void recordProblem(String p) { problems.add(p); }
    void advanceCursor() { cursor++; }

    BlockPlacement placementAt(int i) { return sortedPlacements.get(i); }
    MaterialPool<Item> poolRef() { return pool; }
    SubstitutionRules rulesRef() { return rules; }

    /** Blueprint 包装：placements() 返回已排序的列表。 */
    private record SortedBlueprint(String name, BlockPos origin, List<BlockPlacement> placements)
            implements Blueprint {
        @Override public String name() { return name; }
        @Override public BlockPos origin() { return origin; }
        @Override public List<BlockPlacement> placements() { return placements; }
    }
}
