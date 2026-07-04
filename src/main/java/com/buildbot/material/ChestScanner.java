package com.buildbot.material;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 扫描玩家周围半径内的可取材容器（箱子/木桶/潜影盒等任何实现 {@link Container} 的方块实体）。
 * 排除清单通过坐标集合过滤。
 *
 * <p>依赖 MC 类，靠编译验证 + 游戏内手测（计划任务 14）。
 */
public class ChestScanner {

    /** 一个被扫描到的容器：坐标 + 当前物品快照（copy，避免持有世界内部引用）。 */
    public record ChestInfo(BlockPos pos, List<ItemStack> snapshot) {}

    /**
     * 扫描 center 半径 radius（立方体）内所有 Container 方块实体，排除 excluded 中的坐标。
     *
     * @return 非空容器的 ChestInfo 列表
     */
    public static List<ChestInfo> scan(Level level, BlockPos center, int radius, Set<BlockPos> excluded) {
        List<ChestInfo> result = new ArrayList<>();
        for (BlockPos pos : iterateBox(center, radius)) {
            if (excluded.contains(pos)) continue;
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof Container inv)) continue;
            if (isEmptyContainer(inv)) continue;
            result.add(new ChestInfo(pos.immutable(), snapshot(inv)));
        }
        return result;
    }

    private static List<BlockPos> iterateBox(BlockPos center, int radius) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    out.add(center.offset(x, y, z));
                }
            }
        }
        return out;
    }

    private static boolean isEmptyContainer(Container inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (!inv.getItem(i).isEmpty()) return false;
        }
        return true;
    }

    private static List<ItemStack> snapshot(Container inv) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty()) out.add(s.copy());
        }
        return out;
    }
}
