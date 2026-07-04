package com.buildbot.material;

import com.buildbot.blueprint.Blueprint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 取材引擎：统计需求 -> 校验缺口 -> 从箱子实际取出物品到 {@link MaterialPool}。
 *
 * <p>单人世界无并发，直接修改箱子 inventory（玩家能看到材料被拿走）。
 * 若材料不足，返回缺口而不开始建造。
 *
 * <p>注意：{@code MaterialPool<Item>} 中 Item 是注册表键，世界加载后即可用，
 * 不受 26.1 "ItemStack 不能在世界加载前创建" 限制——本类运行时世界必然已加载。
 */
public class MaterialGatherer {

    /** 取材结果。shortfalls 为空表示材料充足，可开始建造。 */
    public record GatherResult(MaterialPool<Item> pool, Map<Item, Integer> shortfalls) {
        public boolean hasShortfall() { return !shortfalls.isEmpty(); }
    }

    /**
     * 执行取材。
     *
     * @param level    世界（用于打开箱子 BlockEntity）
     * @param blueprint 蓝图（提供材料需求）
     * @param chests   已扫描（已排除）的箱子列表
     * @return 取材结果；如有缺口则 pool 仅含部分材料、shortfalls 列出缺口
     */
    public GatherResult gather(Level level, Blueprint blueprint, List<ChestScanner.ChestInfo> chests) {
        Map<Item, Integer> requirements = blueprint.materialRequirements();

        // 1. 统计所有箱子里每种物品的可用量
        Map<Item, Integer> available = new HashMap<>();
        for (ChestScanner.ChestInfo c : chests) {
            for (ItemStack s : c.snapshot()) {
                available.merge(s.getItem(), s.getCount(), Integer::sum);
            }
        }

        // 2. 校验缺口（任意 Item 可用量 < 需求量 -> 记录缺口，不取材）
        Map<Item, Integer> shortfalls = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> req : requirements.entrySet()) {
            int have = available.getOrDefault(req.getKey(), 0);
            if (have < req.getValue()) {
                shortfalls.put(req.getKey(), req.getValue() - have);
            }
        }
        if (!shortfalls.isEmpty()) {
            return new GatherResult(new MaterialPool<>(), shortfalls);
        }

        // 3. 实际取材：从箱子取出物品，放入 pool
        MaterialPool<Item> pool = new MaterialPool<>();
        Map<Item, Integer> stillNeeded = new HashMap<>(requirements);
        for (ChestScanner.ChestInfo c : chests) {
            Container inv = openContainer(level, c.pos());
            if (inv == null) continue;
            for (int slot = 0; slot < inv.getContainerSize(); slot++) {
                ItemStack stack = inv.getItem(slot);
                if (stack.isEmpty()) continue;
                Item item = stack.getItem();
                Integer need = stillNeeded.get(item);
                if (need == null || need <= 0) continue;
                int take = Math.min(need, stack.getCount());
                // 直接扣减该格数量（setCount 在 26.1 仍可用）
                stack.setCount(stack.getCount() - take);
                pool.add(item, take);
                int left = need - take;
                if (left <= 0) stillNeeded.remove(item);
                else stillNeeded.put(item, left);
            }
        }
        return new GatherResult(pool, Map.of());
    }

    /** 打开箱子 BlockEntity 的 Container；非容器返回 null。 */
    private Container openContainer(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof Container inv ? inv : null;
    }
}
