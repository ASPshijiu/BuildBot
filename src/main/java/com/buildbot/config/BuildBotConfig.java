package com.buildbot.config;

import com.buildbot.BuildBotMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;

/**
 * BuildBot 运行时配置。持久化到 {@code config/buildbot.json}。单例，游戏启动时加载。
 *
 * <p>字段：
 * <ul>
 *   <li>{@code scanRadius} 扫描箱子半径（默认 32）</li>
 *   <li>{@code blocksPerTick} 每 tick 放置方块数（默认 16，限速避免卡服）</li>
 *   <li>{@code allowSubstitution} 是否允许等价替代（默认 true）</li>
 *   <li>{@code clearExisting} 是否清理原位已有方块（默认 true）</li>
 *   <li>{@code excludedChests} 排除的箱子坐标集合</li>
 * </ul>
 */
public class BuildBotConfig {
    private static final BuildBotConfig INSTANCE = new BuildBotConfig();
    private static final Path PATH = Paths.get("config", "buildbot.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private int scanRadius = 32;
    private int blocksPerTick = 16;
    private boolean allowSubstitution = true;
    private boolean clearExisting = true;
    private final Set<BlockPos> excludedChests = new HashSet<>();

    public static BuildBotConfig get() { return INSTANCE; }

    public int scanRadius() { return scanRadius; }
    public void setScanRadius(int v) { this.scanRadius = v; }

    public int blocksPerTick() { return blocksPerTick; }
    public void setBlocksPerTick(int v) { this.blocksPerTick = v; }

    public boolean allowSubstitution() { return allowSubstitution; }
    public void setAllowSubstitution(boolean v) { this.allowSubstitution = v; }

    public boolean clearExisting() { return clearExisting; }
    public void setClearExisting(boolean v) { this.clearExisting = v; }

    public Set<BlockPos> excludedChests() { return excludedChests; }

    /** 从 config/buildbot.json 加载；文件不存在则用默认值。 */
    public static void load() {
        try {
            if (!Files.exists(PATH)) return;
            String json = Files.readString(PATH);
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            if (o.has("scanRadius")) INSTANCE.scanRadius = o.get("scanRadius").getAsInt();
            if (o.has("blocksPerTick")) INSTANCE.blocksPerTick = o.get("blocksPerTick").getAsInt();
            if (o.has("allowSubstitution")) INSTANCE.allowSubstitution = o.get("allowSubstitution").getAsBoolean();
            if (o.has("clearExisting")) INSTANCE.clearExisting = o.get("clearExisting").getAsBoolean();
            INSTANCE.excludedChests.clear();
            if (o.has("excludedChests")) {
                for (var e : o.getAsJsonArray("excludedChests")) {
                    var c = e.getAsJsonObject();
                    INSTANCE.excludedChests.add(new BlockPos(
                            c.get("x").getAsInt(), c.get("y").getAsInt(), c.get("z").getAsInt()));
                }
            }
        } catch (Exception ex) {
            BuildBotMod.LOGGER.warn("Failed to load buildbot config", ex);
        }
    }

    /** 保存到 config/buildbot.json。 */
    public static void save() {
        try {
            Files.createDirectories(PATH.getParent());
            JsonObject o = new JsonObject();
            o.addProperty("scanRadius", INSTANCE.scanRadius);
            o.addProperty("blocksPerTick", INSTANCE.blocksPerTick);
            o.addProperty("allowSubstitution", INSTANCE.allowSubstitution);
            o.addProperty("clearExisting", INSTANCE.clearExisting);
            JsonArray arr = new JsonArray();
            for (BlockPos p : INSTANCE.excludedChests) {
                JsonObject c = new JsonObject();
                c.addProperty("x", p.getX());
                c.addProperty("y", p.getY());
                c.addProperty("z", p.getZ());
                arr.add(c);
            }
            o.add("excludedChests", arr);
            Files.writeString(PATH, GSON.toJson(o));
        } catch (Exception ex) {
            BuildBotMod.LOGGER.warn("Failed to save buildbot config", ex);
        }
    }
}
