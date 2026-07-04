package com.buildbot.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 一个需要放置的方块：世界绝对坐标 + 目标方块状态。
 * 所有蓝图数据源的最终统一形态。
 */
public record BlockPlacement(BlockPos worldPos, BlockState target) {
}
