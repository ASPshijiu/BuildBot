package com.buildbot.build;

import java.util.HashMap;
import java.util.Map;

/**
 * 等价替代规则：哪些方块/物品在建造时可互相替代。
 * 用并查集（Union-Find）维护等价类，支持路径压缩。
 *
 * <p>用字符串 id（如 {@code minecraft:oak_planks}）作为 key，便于纯逻辑单测，
 * 运行时由调用方从 {@code Item}/{@code Block} 转换得到 id。
 *
 * <p>内置默认等价类：木板互通、原木互通、石头/圆石/深板岩互通。
 * 可通过 {@link #addEquivalenceClass(String...)} 扩展，与默认合并。
 */
public class SubstitutionRules {

    private final Map<String, String> parent = new HashMap<>();

    /** 创建空规则集（无任何替代关系）。 */
    public SubstitutionRules() {}

    /** 内置默认等价类。 */
    public static SubstitutionRules defaults() {
        SubstitutionRules r = new SubstitutionRules();
        r.addEquivalenceClass(
                "minecraft:oak_planks", "minecraft:spruce_planks", "minecraft:birch_planks",
                "minecraft:jungle_planks", "minecraft:acacia_planks", "minecraft:dark_oak_planks",
                "minecraft:mangrove_planks", "minecraft:cherry_planks", "minecraft:bamboo_planks",
                "minecraft:crimson_planks", "minecraft:warped_planks");
        r.addEquivalenceClass(
                "minecraft:oak_log", "minecraft:spruce_log", "minecraft:birch_log",
                "minecraft:jungle_log", "minecraft:acacia_log", "minecraft:dark_oak_log",
                "minecraft:mangrove_log", "minecraft:cherry_log", "minecraft:bamboo_log",
                "minecraft:crimson_stem", "minecraft:warped_stem");
        r.addEquivalenceClass("minecraft:stone", "minecraft:cobblestone", "minecraft:deepslate");
        return r;
    }

    /** 添加一个等价类（任意数量成员，全部互通）。 */
    public void addEquivalenceClass(String... ids) {
        if (ids.length == 0) return;
        String root = ids[0];
        for (int i = 1; i < ids.length; i++) {
            union(root, ids[i]);
        }
    }

    /** 判断两个 id 是否等价（相同或属于同一等价类）。 */
    public boolean areEquivalent(String a, String b) {
        if (a.equals(b)) return true;
        String ra = find(a), rb = find(b);
        return ra != null && ra.equals(rb);
    }

    private void union(String a, String b) {
        parent.putIfAbsent(a, a);
        parent.putIfAbsent(b, b);
        String ra = find(a), rb = find(b);
        if (!ra.equals(rb)) parent.put(ra, rb);
    }

    private String find(String x) {
        if (!parent.containsKey(x)) return null;
        String root = x;
        while (!parent.get(root).equals(root)) root = parent.get(root);
        // 路径压缩
        String cur = x;
        while (!parent.get(cur).equals(root)) {
            String next = parent.get(cur);
            parent.put(cur, root);
            cur = next;
        }
        return root;
    }
}
