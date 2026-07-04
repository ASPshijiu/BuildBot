package com.buildbot.blueprint;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 方案 A：从玩家当前 Litematica 投影读取蓝图。
 *
 * <p>通过反射调用 Litematica 内部类（{@code fi.dy.masa.litematica.data.DataManager} /
 * {@code SchematicPlacementManager}）。Litematica 作为可选依赖（recommends），
 * 不在场则本类不可用。
 *
 * <p>所有 Litematica 类引用都包裹在 try/catch ReflectiveOperationException 中，
 * 失败时抛 {@link LitematicaUnavailableException} 由上层（GUI）降级到文件模式。
 * 绝不让 Litematica 的内部 API 异常影响 mod 主流程。
 *
 * <p><b>关于 {@code extractBlocks}：</b>方块提取的完整实现依赖 Litematica 26.1 的
 * SchematicPlacement / Schematic 内部 API，方法签名对版本敏感。首版返回空列表
 * （拿到 origin + 名字，方块留空），保证编译和反射框架可用；方块提取在能跑游戏的
 * 开发环境用断点确认 API 后补全（计划任务 15）。即使初版只有 origin，文件模式
 * （{@link NbtBlueprintParser}）已能完整支持建造，功能不被阻塞。
 */
public class LitematicaAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/Litematica");

    /** Litematica mod 是否已加载（运行时检测，非编译期依赖）。 */
    public static boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded("litematica");
    }

    /**
     * 读取当前 Litematica 投影列表。
     *
     * @return 所有激活的 placement（每个含 origin；方块布局首版为空，见类注释）
     * @throws LitematicaUnavailableException Litematica 未加载或反射调用失败
     */
    public static List<Blueprint> readActivePlacements() throws LitematicaUnavailableException {
        if (!isAvailable()) {
            throw new LitematicaUnavailableException("Litematica not loaded");
        }
        try {
            return doRead();
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("Failed to read Litematica placements (API changed?)", e);
            throw new LitematicaUnavailableException("Litematica API call failed: " + e.getMessage());
        }
    }

    /**
     * 实际反射调用。隔离在单独方法以便 mock 测试。
     *
     * <p>调用链（基于 masa pre-rewrite 源码，{@code fi.dy.masa.litematica}）：
     * <pre>
     *   DataManager.getSchematicPlacementManager()
     *     .getAllSchematicPlacements()  -> List&lt;SchematicPlacement&gt;
     *   每个 placement: getName() -> String; getOrigin() -> BlockPos-like
     * </pre>
     * 注意 masa 的 BlockPos 是 {@code fi.dy.masa.malilib.util.PositionUtils}，
     * 需反射调 getX/Y/Z 转成 net.minecraft.core.BlockPos。
     *
     * <p>方法名/返回类型按实际 Litematica 26.1 内部 API 调整（首次接入时断点确认）。
     */
    @SuppressWarnings("unchecked")
    private static List<Blueprint> doRead() throws ReflectiveOperationException {
        List<Blueprint> out = new ArrayList<>();

        Class<?> dataManager = Class.forName("fi.dy.masa.litematica.data.DataManager");
        Object mgr = dataManager.getMethod("getSchematicPlacementManager").invoke(null);
        List<Object> placements = (List<Object>) mgr.getClass()
                .getMethod("getAllSchematicPlacements").invoke(mgr);

        for (Object placement : placements) {
            String name = (String) placement.getClass().getMethod("getName").invoke(placement);
            Object masaOrigin = placement.getClass().getMethod("getOrigin").invoke(placement);
            BlockPos origin = masaOriginToMc(masaOrigin);
            List<BlockPlacement> blocks = extractBlocks(placement, origin);
            out.add(new ParsedBlueprint(name, origin, blocks));
        }
        return out;
    }

    private static BlockPos masaOriginToMc(Object masaPos) throws ReflectiveOperationException {
        int x = (int) masaPos.getClass().getMethod("getX").invoke(masaPos);
        int y = (int) masaPos.getClass().getMethod("getY").invoke(masaPos);
        int z = (int) masaPos.getClass().getMethod("getZ").invoke(masaPos);
        return new BlockPos(x, y, z);
    }

    /**
     * 从 Schematic 提取方块布局。
     *
     * <p>初版返回空——有意为之的降级。Schematic API（sub-region boxes / palette /
     * BlockStates 容器）方法签名对 Litematica 版本敏感，需游戏内断点确认后补全。
     * 返回空不破坏流水线（只是此蓝图无方块要建）；建造功能由文件模式兜底。
     * 完整实现见计划任务 15。
     */
    private static List<BlockPlacement> extractBlocks(Object placement, BlockPos origin)
            throws ReflectiveOperationException {
        LOGGER.debug("extractBlocks not fully implemented (task 15); returning empty. origin={}", origin);
        return new ArrayList<>();
    }

    /** Litematica 不可用时抛出的异常，供 GUI 降级处理。 */
    public static class LitematicaUnavailableException extends Exception {
        public LitematicaUnavailableException(String msg) { super(msg); }
    }

    /** Blueprint 简单实现。 */
    private record ParsedBlueprint(String name, BlockPos origin, List<BlockPlacement> placements)
            implements Blueprint {
        @Override public String name() { return name; }
        @Override public BlockPos origin() { return origin; }
        @Override public List<BlockPlacement> placements() { return placements; }
    }
}
