package com.buildbot.blueprint;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 从玩家当前 Litematica 投影读取蓝图。
 *
 * <p><b>实现思路（参考 aleksilassila/litematica-printer 的方案 A）：</b>
 * Litematica 已经把激活的投影实时"打印"进了一个虚拟世界 {@link WorldSchematic}，
 * 所有 sub-region 偏移、镜像、旋转、palette 解码它都算好了。这里只需：
 * <ol>
 *   <li>{@link SchematicWorldHandler#getSchematicWorld()} 拿虚拟世界</li>
 *   <li>遍历每个 placement 的 {@link SchematicPlacement#getSubRegionBoxes} 拿包围盒</li>
 *   <li>对包围盒内每格 {@link WorldSchematic#getBlockState(BlockPos)} 取目标方块（已是世界绝对坐标）</li>
 * </ol>
 * 完全不用自己处理 sub-region 数学 / palette 解码。
 *
 * <p><b>限制：</b>{@code WorldSchematic} 只 populate 玩家附近已加载的 chunk；
 * 远处返回 air。对"玩家在现场自动建造"的场景足够。
 *
 * <p>Litematica 作为运行时可选依赖（fabric.mod.json 的 recommends）。
 * 本类直接 import Litematica 类，故 Litematica 不在场时本类不可用——
 * 由 {@link #isAvailable()} 检测，调用方据此前置判断。
 */
public class LitematicaAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/Litematica");

    /** Litematica 是否已加载（运行时检测）。 */
    public static boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded("litematica");
    }

    /**
     * 读取当前 Litematica 激活投影。
     *
     * @return 所有激活且 enabled 的 placement（每个含 origin + 实际方块布局）
     * @throws LitematicaUnavailableException Litematica 未加载，或虚拟世界未就绪
     */
    public static List<Blueprint> readActivePlacements() throws LitematicaUnavailableException {
        if (!isAvailable()) {
            throw new LitematicaUnavailableException("Litematica 未加载");
        }
        WorldSchematic sw = SchematicWorldHandler.getSchematicWorld();
        if (sw == null) {
            throw new LitematicaUnavailableException("投影虚拟世界未就绪（先在 Litematica 里加载一个投影）");
        }
        List<SchematicPlacement> placements = DataManager.getSchematicPlacementManager()
                .getAllSchematicsPlacements();   // 注意方法名带 s
        List<Blueprint> out = new ArrayList<>();
        for (SchematicPlacement placement : placements) {
            if (!placement.isEnabled()) continue;
            out.add(buildBlueprint(placement, sw));
        }
        LOGGER.info("读取到 {} 个激活投影", out.size());
        return out;
    }

    private static Blueprint buildBlueprint(SchematicPlacement placement, WorldSchematic sw) {
        BlockPos origin = placement.getOrigin();
        String name = placement.getName();
        List<BlockPlacement> blocks = new ArrayList<>();

        // 遍历每个 sub-region 的包围盒，逐格查询 WorldSchematic
        var boxes = placement.getSubRegionBoxes(RequiredEnabled.PLACEMENT_ENABLED);
        for (Box box : boxes.values()) {
            BlockPos p1 = box.getPos1();
            BlockPos p2 = box.getPos2();
            if (p1 == null || p2 == null) continue;
            int minX = Math.min(p1.getX(), p2.getX()), maxX = Math.max(p1.getX(), p2.getX());
            int minY = Math.min(p1.getY(), p2.getY()), maxY = Math.max(p1.getY(), p2.getY());
            int minZ = Math.min(p1.getZ(), p2.getZ()), maxZ = Math.max(p1.getZ(), p2.getZ());

            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        cursor.set(x, y, z);
                        BlockState target = sw.getBlockState(cursor);
                        if (target == null || target.isAir()) continue;
                        blocks.add(new BlockPlacement(new BlockPos(x, y, z), target));
                    }
                }
            }
        }
        LOGGER.info("投影 '{}' @ {}: {} 个方块", name, origin, blocks.size());
        return new ParsedBlueprint(name, origin, List.copyOf(blocks));
    }

    /** Litematica 不可用时抛出，供 GUI 降级到文件模式。 */
    public static class LitematicaUnavailableException extends Exception {
        public LitematicaUnavailableException(String msg) { super(msg); }
    }

    private record ParsedBlueprint(String name, BlockPos origin, List<BlockPlacement> placements)
            implements Blueprint {
        @Override public String name() { return name; }
        @Override public BlockPos origin() { return origin; }
        @Override public List<BlockPlacement> placements() { return placements; }
    }
}
