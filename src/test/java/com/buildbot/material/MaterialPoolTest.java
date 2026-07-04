package com.buildbot.material;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MaterialPool 纯逻辑测试，用 String 代替 Item 作为 key，
 * 避免在 JUnit 环境（无 Minecraft 注册表）初始化 Item 类。
 * 运行时池子声明为 MaterialPool<Item>，逻辑相同。
 */
class MaterialPoolTest {

    private static final String STONE = "minecraft:stone";
    private static final String OAK_PLANKS = "minecraft:oak_planks";
    private static final String DIRT = "minecraft:dirt";

    @Test
    void addAccumulatesCount() {
        MaterialPool<String> pool = new MaterialPool<>();
        pool.add(STONE, 32);
        pool.add(STONE, 16);
        assertEquals(48, pool.available(STONE));
    }

    @Test
    void addZeroOrNegativeIsNoop() {
        MaterialPool<String> pool = new MaterialPool<>();
        pool.add(STONE, 0);
        pool.add(STONE, -5);
        assertEquals(0, pool.available(STONE));
    }

    @Test
    void consumeSucceedsWhenEnough() {
        MaterialPool<String> pool = new MaterialPool<>();
        pool.add(OAK_PLANKS, 10);
        assertTrue(pool.consume(OAK_PLANKS, 4));
        assertEquals(6, pool.available(OAK_PLANKS));
    }

    @Test
    void consumeExactAmountRemovesEntry() {
        MaterialPool<String> pool = new MaterialPool<>();
        pool.add(OAK_PLANKS, 5);
        assertTrue(pool.consume(OAK_PLANKS, 5));
        assertEquals(0, pool.available(OAK_PLANKS));
    }

    @Test
    void consumeFailsAndDoesNotMutateWhenInsufficient() {
        MaterialPool<String> pool = new MaterialPool<>();
        pool.add(OAK_PLANKS, 3);
        assertFalse(pool.consume(OAK_PLANKS, 5));
        assertEquals(3, pool.available(OAK_PLANKS));
    }

    @Test
    void consumeUnknownItemFails() {
        MaterialPool<String> pool = new MaterialPool<>();
        assertFalse(pool.consume(DIRT, 1));
    }

    @Test
    void consumeZeroAlwaysSucceeds() {
        MaterialPool<String> pool = new MaterialPool<>();
        assertTrue(pool.consume(DIRT, 0));
    }

    @Test
    void snapshotIsImmutableCopy() {
        MaterialPool<String> pool = new MaterialPool<>();
        pool.add(STONE, 10);
        var snap = pool.snapshot();
        assertEquals(10, snap.get(STONE));
        assertThrows(UnsupportedOperationException.class, () -> snap.put(STONE, 99));
    }
}
