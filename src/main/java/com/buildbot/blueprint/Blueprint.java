package com.buildbot.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 蓝图数据层统一接口。两套实现（Litematica 适配器、NBT 解析器）都产出此接口。
 * 下游取材/建造引擎只依赖此接口，不关心数据来源。
 */
public interface Blueprint {
    /** 蓝图名（文件名或 Litematica placement 名）。 */
    String name();

    /** 世界绝对原点。Litematica 模式为运行时 origin；文件模式为玩家指定坐标。 */
    BlockPos origin();

    /** 所有需放置的方块（已换算成绝对坐标，已剔除空气）。 */
    List<BlockPlacement> placements();

    /** 材料需求统计：每种物品 -> 数量。默认从 placements 派生。 */
    default Map<Item, Integer> materialRequirements() {
        return placements().stream()
                .map(p -> p.target().getBlock().asItem())
                .filter(item -> item != Items.AIR)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.summingInt(i -> 1)));
    }
}
