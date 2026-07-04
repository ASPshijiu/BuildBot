package com.buildbot.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析 .litematica 文件（gzip NBT）为 Blueprint。
 * 不依赖 Litematica mod，纯服务端可运行。
 *
 * 文件结构（gzip 压缩的 NBT）：
 * <pre>
 * Root {
 *   Metadata: Compound
 *   Regions: Compound {
 *     &lt;regionName&gt;: Compound {
 *       Position: {x,y,z}              // 子区域相对原点偏移
 *       Size: {x,y,z}                  // 尺寸（可能为负，表示方向）
 *       BlockStatePalette: List[Compound]  // palette 索引 -> BlockState
 *       BlockStates: LongArray         // 紧凑位打包的 palette 索引数组
 *     }
 *   }
 * }
 * </pre>
 *
 * BlockStates 遍历顺序：x -> z -> y（y 最内层），与 Litematica LitematicaBlockStateContainer 对齐。
 *
 * <p>26.1 NBT API 注记：{@code getCompound}/{@code getInt} 等返回 Optional，
 * 故此处统一用 {@code *OrEmpty} / {@code *Or} 便利方法取值。
 */
public class NbtBlueprintParser {

    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/NbtParser");

    /**
     * 从已读入的 NBT 根 compound 构造 Blueprint。
     *
     * @param root   .litematica 解压后的根 NBT
     * @param origin 世界绝对原点（文件模式由玩家指定；Litematica 运行时 origin 由适配器提供）
     * @param name   蓝图名
     */
    public static Blueprint parse(CompoundTag root, BlockPos origin, String name) {
        List<BlockPlacement> out = new ArrayList<>();
        CompoundTag regions = root.getCompoundOrEmpty("Regions");
        for (String regionName : regions.keySet()) {
            CompoundTag region = regions.getCompoundOrEmpty(regionName);
            parseRegion(region, origin, out);
        }
        LOGGER.info("Parsed blueprint '{}': {} blocks, origin={}", name, out.size(), origin);
        return new ParsedBlueprint(name, origin, List.copyOf(out));
    }

    private static void parseRegion(CompoundTag region, BlockPos origin, List<BlockPlacement> out) {
        CompoundTag pos = region.getCompoundOrEmpty("Position");
        CompoundTag size = region.getCompoundOrEmpty("Size");
        int offX = pos.getIntOr("x", 0), offY = pos.getIntOr("y", 0), offZ = pos.getIntOr("z", 0);
        int szX = size.getIntOr("x", 0), szY = size.getIntOr("y", 0), szZ = size.getIntOr("z", 0);

        // 归一化负 Size：min(0, size) 为相对起点，abs(size) 为长度
        int minX = Math.min(0, szX), lenX = Math.abs(szX);
        int minY = Math.min(0, szY), lenY = Math.abs(szY);
        int minZ = Math.min(0, szZ), lenZ = Math.abs(szZ);

        ListTag paletteList = region.getListOrEmpty("BlockStatePalette");
        BlockState[] palette = new BlockState[paletteList.size()];
        for (int i = 0; i < paletteList.size(); i++) {
            palette[i] = readBlockState(paletteList.getCompoundOrEmpty(i));
        }

        Tag blockStatesTag = region.get("BlockStates");
        if (!(blockStatesTag instanceof LongArrayTag lat)) {
            LOGGER.warn("Region missing BlockStates LongArray; skipping");
            return;
        }
        long[] packed = lat.getAsLongArray();
        int bits = Math.max(2, BitArray.bitsPerEntry(palette.length));

        // Litematica 遍历顺序：x -> z -> y（y 最内层）
        int idx = 0;
        for (int y = 0; y < lenY; y++) {
            for (int z = 0; z < lenZ; z++) {
                for (int x = 0; x < lenX; x++) {
                    int palIdx = BitArray.get(packed, bits, idx++);
                    if (palIdx < 0 || palIdx >= palette.length) continue;
                    BlockState state = palette[palIdx];
                    if (state == null || state.isAir()) continue;
                    int wx = origin.getX() + offX + minX + x;
                    int wy = origin.getY() + offY + minY + y;
                    int wz = origin.getZ() + offZ + minZ + z;
                    out.add(new BlockPlacement(new BlockPos(wx, wy, wz), state));
                }
            }
        }
    }

    private static BlockState readBlockState(CompoundTag tag) {
        String name = tag.getStringOr("Name", "");
        if (name.isEmpty()) return null;
        Identifier id = Identifier.tryParse(name);
        if (id == null) {
            LOGGER.warn("Invalid block id in palette: {}", name);
            return null;
        }
        Block block = BuiltInRegistries.BLOCK.getValue(id);
        if (block == null) {
            LOGGER.warn("Unknown block in palette: {}", name);
            return null;
        }
        // 本期只取默认 BlockState；蓝图带朝向属性的精确还原留作后续扩展。
        return block.defaultBlockState();
    }

    /** Blueprint 的简单实现。 */
    private record ParsedBlueprint(String name, BlockPos origin, List<BlockPlacement> placements)
            implements Blueprint {
        @Override public String name() { return name; }
        @Override public BlockPos origin() { return origin; }
        @Override public List<BlockPlacement> placements() { return placements; }
    }
}
