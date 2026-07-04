package com.buildbot.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * NbtBlueprintParser 端到端测试。
 *
 * <p><b>测试环境限制：</b>解析器依赖 {@code BuiltInRegistries.BLOCK}，其初始化需要
 * MC 的完整 launcher 环境（DataFixer 上层），普通 Gradle test JVM 无法提供
 * （{@code Bootstrap.bootStrap()} 会在 {@code Util.fetchChoiceType} 处失败）。
 * 因此这些测试标注 {@code @Disabled}，靠<b>游戏内手测</b>验证（见计划任务 14 步骤 4）。
 *
 * <p>解析器的核心逻辑（long[] 位解包）已由 {@link BitArrayTest} 的 5 个纯逻辑测试覆盖。
 * 这里保留测试代码作为手测时的回归脚本，并在游戏内通过临时客户端测试 harness 跑。
 */
@Disabled("依赖 MC 注册表初始化；需游戏内/客户端 dev 环境运行，见计划任务 14")
class NbtBlueprintParserTest {

    /**
     * 构造一个 1x2x1（两格石头）的最小蓝图，验证整条解析链路：
     * palette [air, stone]，两格都取 palette 索引 1（石头）。
     */
    @Test
    void parseMinimalTwoStoneBlocks() {
        CompoundTag root = new CompoundTag();
        CompoundTag regions = new CompoundTag();

        CompoundTag region = new CompoundTag();
        CompoundTag pos = new CompoundTag();
        pos.putInt("x", 0); pos.putInt("y", 0); pos.putInt("z", 0);
        region.put("Position", pos);

        CompoundTag size = new CompoundTag();
        size.putInt("x", 1); size.putInt("y", 2); size.putInt("z", 1);
        region.put("Size", size);

        // palette: [air, stone]
        ListTag palette = new ListTag();
        CompoundTag air = new CompoundTag(); air.putString("Name", "minecraft:air"); palette.add(air);
        CompoundTag stone = new CompoundTag(); stone.putString("Name", "minecraft:stone"); palette.add(stone);
        region.put("BlockStatePalette", palette);

        // 2 entries, palette size 2 -> bits=2. 两格石头 = 索引 1, 1.
        long[] packed = new long[1];
        packed[0] = 1L | (1L << 2);  // entry0=1, entry1=1
        region.put("BlockStates", new LongArrayTag(packed));

        regions.put("r1", region);
        root.put("Regions", regions);

        Blueprint bp = NbtBlueprintParser.parse(root, new BlockPos(100, 64, 100), "test");

        assertEquals(2, bp.placements().size(), "应解析出 2 个石头方块");
        // 两格都在 x=100，y=64 和 65
        assertTrue(bp.placements().stream().allMatch(p -> p.worldPos().getX() == 100));
        assertEquals(Blocks.STONE.defaultBlockState(),
                bp.placements().get(0).target());
    }

    /**
     * 验证 air 被剔除：palette 含 air 和 stone，但 BlockStates 全指向 air，
     * 解析后应得到 0 个 placement。
     */
    @Test
    void airBlocksAreSkipped() {
        CompoundTag root = new CompoundTag();
        CompoundTag regions = new CompoundTag();
        CompoundTag region = new CompoundTag();

        CompoundTag pos = new CompoundTag();
        pos.putInt("x", 0); pos.putInt("y", 0); pos.putInt("z", 0);
        region.put("Position", pos);
        CompoundTag size = new CompoundTag();
        size.putInt("x", 1); size.putInt("y", 1); size.putInt("z", 1);
        region.put("Size", size);

        ListTag palette = new ListTag();
        CompoundTag air = new CompoundTag(); air.putString("Name", "minecraft:air"); palette.add(air);
        region.put("BlockStatePalette", palette);

        long[] packed = new long[1];   // 全 0 -> 全 air
        region.put("BlockStates", new LongArrayTag(packed));

        regions.put("r1", region);
        root.put("Regions", regions);

        Blueprint bp = NbtBlueprintParser.parse(root, new BlockPos(0, 0, 0), "empty");
        assertEquals(0, bp.placements().size(), "air 不应产生 placement");
    }
}
