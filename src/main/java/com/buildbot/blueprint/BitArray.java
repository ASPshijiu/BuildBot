package com.buildbot.blueprint;

/**
 * Litematica BlockStates long[] 的位解包器。
 * 每个条目占 bits 位，紧密打包进 long 数组，每 long 从低位开始装。
 * 与 Litematica LitematicaBitArray 对齐。
 *
 * 纯算术，不依赖 MC 类，可纯 JUnit 测试。
 */
public final class BitArray {
    private BitArray() {}

    /**
     * 根据 palette 大小算每条目位数（最少 2，与 Litematica 一致）。
     * paletteSize=1 时返回 1（实际 Litematica 至少 2，但此处保守允许 1）。
     */
    public static int bitsPerEntry(int paletteSize) {
        if (paletteSize <= 1) return 1;
        return Math.max(2, 32 - Integer.numberOfLeadingZeros(paletteSize - 1));
    }

    /**
     * 从 packed long[] 取第 index 个条目。
     * 每个 long 从最低位开始连续装 64/bits 个条目；条目可能跨越 long 边界。
     *
     * @param data  packed long 数组
     * @param bits  每条目位数
     * @param index 条目索引（从 0 开始）
     * @return 该条目的 palette 索引
     */
    public static int get(long[] data, int bits, int index) {
        long bitIndex = (long) index * bits;
        int startLong = (int) (bitIndex / 64);
        int startOffset = (int) (bitIndex % 64);
        long mask = (1L << bits) - 1L;
        long value = (data[startLong] >>> startOffset) & mask;
        int endOffset = startOffset + bits;
        if (endOffset > 64 && startLong + 1 < data.length) {
            // 条目跨越 long 边界：从下一个 long 的高位取剩余部分
            value |= (data[startLong + 1] << (64 - startOffset)) & mask;
        }
        return (int) value;
    }
}
