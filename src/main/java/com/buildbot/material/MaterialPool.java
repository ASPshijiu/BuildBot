package com.buildbot.material;

import java.util.HashMap;
import java.util.Map;

/**
 * 无实体 bot 的核心抽象：bot 持有的虚拟材料池。
 * 取材引擎从箱子拽物品到这里；建造引擎从这里取材料放置。
 * 单人世界无并发，用普通 HashMap 即可。
 *
 * 泛型化以支持纯逻辑单测（用 String 当 key），
 * 运行时声明为 MaterialPool&lt;net.minecraft.world.item.Item&gt;。
 *
 * @param <T> 物品标识类型（运行时为 Item；测试为 String）
 */
public class MaterialPool<T> {
    private final Map<T, Integer> available = new HashMap<>();

    public void add(T item, int count) {
        if (count <= 0) return;
        available.merge(item, count, Integer::sum);
    }

    public int available(T item) {
        return available.getOrDefault(item, 0);
    }

    /**
     * 尝试消耗 count 个 item。
     * @return 不足时不修改池子并返回 false；足够时扣除并返回 true。
     */
    public boolean consume(T item, int count) {
        if (count <= 0) return true;
        int have = available(item);
        if (have < count) return false;
        int left = have - count;
        if (left == 0) available.remove(item);
        else available.put(item, left);
        return true;
    }

    /** 不可变快照，供外部读取/统计。 */
    public Map<T, Integer> snapshot() {
        return Map.copyOf(available);
    }
}
