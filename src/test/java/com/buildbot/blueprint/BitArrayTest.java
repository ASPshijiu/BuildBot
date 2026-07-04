package com.buildbot.blueprint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BitArrayTest {

    @Test
    void bitsPerEntryMinTwo() {
        assertEquals(1, BitArray.bitsPerEntry(1));
        assertEquals(2, BitArray.bitsPerEntry(2));
        assertEquals(2, BitArray.bitsPerEntry(3));
        assertEquals(2, BitArray.bitsPerEntry(4));
        assertEquals(3, BitArray.bitsPerEntry(5));
        assertEquals(3, BitArray.bitsPerEntry(8));
        assertEquals(4, BitArray.bitsPerEntry(9));
        assertEquals(4, BitArray.bitsPerEntry(16));
    }

    @Test
    void singleLongHoldsManyEntries() {
        // bits=2 -> 一个 long 装 32 个条目
        long[] data = new long[1];
        for (int i = 0; i < 32; i++) {
            writeBits(data, 2, i, i % 4);
        }
        for (int i = 0; i < 32; i++) {
            assertEquals(i % 4, BitArray.get(data, 2, i), "index " + i);
        }
    }

    @Test
    void entrySpansLongBoundary() {
        // bits=5：第 12 个条目起始位 = 60，跨越 64 位边界
        long[] data = new long[2];
        writeBits(data, 5, 12, 17);   // 17 = 10001
        assertEquals(17, BitArray.get(data, 5, 12));
    }

    @Test
    void fourBitEntriesAcrossMultipleLongs() {
        // bits=4，构造 100 个条目，值 0..15 循环，跨多个 long
        int count = 100;
        int bits = 4;
        int longsNeeded = (int) Math.ceil(((long) count * bits) / 64.0);
        long[] data = new long[longsNeeded];
        for (int i = 0; i < count; i++) {
            writeBits(data, bits, i, i % 16);
        }
        for (int i = 0; i < count; i++) {
            assertEquals(i % 16, BitArray.get(data, bits, i), "index " + i);
        }
    }

    @Test
    void largeBitsEightRoundTrip() {
        // bits=8，边界值 255
        long[] data = new long[2];
        writeBits(data, 8, 7, 255);
        writeBits(data, 8, 8, 0);
        writeBits(data, 8, 9, 128);
        assertEquals(255, BitArray.get(data, 8, 7));
        assertEquals(0, BitArray.get(data, 8, 8));
        assertEquals(128, BitArray.get(data, 8, 9));
    }

    /**
     * 对称写入辅助：与 BitArray.get 互逆，供测试构造 packed 数据。
     * 条目跨 long 边界时拆分高低位。
     */
    private static void writeBits(long[] data, int bits, int index, int value) {
        long bitIndex = (long) index * bits;
        int startLong = (int) (bitIndex / 64);
        int startOffset = (int) (bitIndex % 64);
        long masked = (long) value & ((1L << bits) - 1L);
        data[startLong] |= masked << startOffset;
        int endOffset = startOffset + bits;
        if (endOffset > 64 && startLong + 1 < data.length) {
            data[startLong + 1] |= masked >>> (64 - startOffset);
        }
    }
}
