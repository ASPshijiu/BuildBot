# BuildBot 设计规格

> 一个独立的 Fabric 客户端 mod，读取玩家当前 Litematica 投影，自动从附近箱子取材，按蓝图自动建造。

## 1. 目标与非目标

### 目标
- 玩家通过 GUI 面板触发一次"自动建造"。
- 自动读取玩家当前的 Litematica 投影（蓝图布局 + 放置原点），或从 `.litematica` 文件加载蓝图。
- 自动扫描玩家周围半径内的箱子，玩家可在 GUI 排除某些箱子。
- 从可用箱子取出蓝图所需材料。
- 按蓝图逐格放置方块；允许等价替代；清理原位已有方块后再放置。
- 单人世界（integrated server）为主运行环境。

### 非目标（YAGNI，本期不做）
- 多人专用服联机（客户端→服务端网络包同步）。
- 真实服务端实体 bot（pathfinding、AI、血条）。
- 多 bot 协作（先做单执行器，留扩展接口）。
- `.schem` 等其他蓝图格式（先只支持 `.litematica`）。
- 自动合成、自动挖矿获取原材料（只从箱子取成品方块）。

## 2. 运行环境与技术栈

> ⚠️ 26.1 是 Fabric 史上最大的破坏性变更。以下版本/技术基础据官方文档（2026-03-14《Fabric for Minecraft 26.1》+ docs.fabricmc.net/develop/porting）核实。

| 项 | 值 | 来源/说明 |
|---|---|---|
| Minecraft | 26.1.2 | 官方版，未混淆（unobfuscated） |
| Fabric Loader | 0.18.4+ | 玩家运行时装最新 |
| Fabric API | 0.154.0+26.1.2（示例）| 执行时取最新 26.1.x 构建 |
| Gradle | 9.5.0 | 实测（Loom 1.17.8 要求 Gradle 9.5.0 API） |
| Loom 插件 | 1.17.8，插件 ID `net.fabricmc.fabric-loom` | 26.1 起 ID 变更；最新稳定线 1.17.x |
| Java | **25**（LTS）| Loom 1.15 要求；本机已装 `C:/Users/xw130/.devtools/jdk-25.0.3+9` |
| Mappings | **Mojang 官方 mappings**（非 Yarn）| 26.1 起 Yarn 不再官方支持；代码用 Mojang 官方类名 |
| 依赖配置 | `implementation` / `compileOnly`（非 `modImplementation`）| Loom 不再 remap |
| 强运行时依赖 | Litematica（可选，见 §4） | |
| 运行模式 | 单人世界（integrated server 同 JVM） | |

### 26.1 关键 API 变更（影响本 mod 设计）

1. **Mappings = Mojang 官方名**：所有类名用 Mojang 官方名（如 `ResourceLocation` 而非 yarn 的 `Identifier`；`CreativeModeTabEvents` 而非 `ItemGroupEvents`）。代码风格接近 NeoForge，反而和 sibling 的 Steve mod 一致。
2. **Loom 不再 remap**：`modImplementation`/`modCompileOnly`/`remapJar` 全部退场，改用标准 Gradle `implementation`/`compileOnly`，产物直接是普通 `jar`。
3. **`fabric` mod ID 依赖移除**：`fabric.mod.json` 必须依赖 `fabric-api`，不能再依赖 `fabric`。
4. **`ItemStack` 不能在世界加载前创建**：本 mod 的 `MaterialPool` 存 `Item`（注册表键，世界加载前可用），不存 `ItemStack`——天然规避此问题。涉及实际物品操作处（ChestScanner 快照、MaterialGatherer 取材）在运行时执行，那时世界已加载。

**关键约束（单人世界的便利）**：Fabric 客户端 mod 在单人世界里，客户端类与 integrated server 同处一个 JVM。客户端代码既能渲染 GUI、直接调用 Litematica 类，也能通过 `Minecraft.getInstance().getServer()` 拿到 integrated server 直接操作世界方块/箱子。无需网络包。

## 3. 整体架构

一次自动建造 = GUI 触发 → 三段流水线执行。三个职责分离的子系统，通过统一数据结构耦合：

```
┌─────────────────────────────────────────────────────────────┐
│  1. 蓝图数据层 (Blueprint)  ← 统一接口，两套实现            │
│     ├─ LitematicaAdapter   读当前投影(origin+布局+材料表)   │
│     └─ NbtBlueprintParser  解析 .litematica 文件           │
│     输出：Blueprint { 原点, List<BlockPlacement> }          │
├─────────────────────────────────────────────────────────────┤
│  2. 取材引擎 (MaterialGatherer)                             │
│     ├─ 扫描玩家半径内箱子 → 排除清单过滤                    │
│     ├─ 按 Blueprint 统计材料需求                            │
│     └─ 从箱子 ItemStack 拽出材料 → 暂存到虚拟材料池         │
├─────────────────────────────────────────────────────────────┤
│  3. 建造引擎 (BuildEngine)                                  │
│     ├─ 按顺序遍历 BlockPlacement（从下到上、分区）          │
│     ├─ 等价替代匹配（任意木板代木板等）                     │
│     ├─ 清理原位（已有非空气方块 → 拆除）→ 放置             │
│     └─ 限速：N blocks/tick，状态机驱动                      │
└─────────────────────────────────────────────────────────────┘
```

### 核心数据结构
```java
// 数据层输出，下游统一消费
record BlockPlacement(BlockPos worldPos, BlockState target) {}

interface Blueprint {
    String name();
    BlockPos origin();                    // 世界绝对原点
    List<BlockPlacement> placements();    // 所有需放置的方块（已换算成绝对坐标）
    default Map<Item, Integer> materialRequirements(); // 材料需求统计（可由 placements 派生）
}

// 建造执行器持有的虚拟材料池，"无实体 bot"的核心抽象
class MaterialPool {
    Map<Item, Integer> available;  // 当前持有的每种物品数量
    boolean consume(Item item, int count);
    void add(ItemStack stack);
}
```

### 包结构
```
com.buildbot
  ├── BuildBotMod.java              ModInitializer 入口
  ├── blueprint/                    数据层
  │     ├── Blueprint.java
  │     ├── BlockPlacement.java
  │     ├── LitematicaAdapter.java  方案A
  │     └── NbtBlueprintParser.java 方案B
  ├── material/
  │     ├── MaterialPool.java
  │     ├── ChestScanner.java       扫描+排除
  │     └── MaterialGatherer.java   取材执行
  ├── build/
  │     ├── BuildEngine.java        限速状态机
  │     ├── BuildTask.java          一次建造任务的状态
  │     └── SubstitutionRules.java  等价替代规则
  ├── ui/
  │     ├── BuildBotScreen.java     主 GUI
  │     └── ChestPickerScreen.java  箱子勾选/排除
  ├── command/                      命令后备（可选）
  │     └── BuildBotCommands.java
  └── config/
        └── BuildBotConfig.java     持久化排除清单、限速参数
```

## 4. 数据获取：方案 C 混合

### 方案 A：LitematicaAdapter（读当前投影）
- 通过 `fabric.mod.json` 把 Litematica 声明为**可选依赖**（`recommends`，非硬 `depends`），运行时用反射检测类是否存在：
  ```java
  boolean hasLitematica = FabricLoader.getInstance().isModLoaded("litematica");
  ```
- 若存在，通过反射/直接 import 调用：
  - `DataManager.getSchematicPlacementManager().getAllSchematicPlacements()` → 当前放置的蓝图列表（每个含 `origin` BlockPos）
  - 从 placement 取 `Schematic` → 遍历 sub-regions 的 palette + BlockStates，解出每个相对坐标的 BlockState
  - 材料表：`DataManager.getMaterialList()`（若玩家已打开过材料表 GUI，可拿现成的；否则自己从布局统计）
- **风险与缓解**：Litematica 内部类无 API 契约。所有对 Litematica 类的引用隔离在 `LitematicaAdapter` 一个文件里，并包 `try/catch ReflectiveOperationException`，失败时降级提示"无法读当前投影，请改用文件模式"。绝不让 Litematica 异常影响 mod 主流程。

### 方案 B：NbtBlueprintParser（解析文件）
- `.litematica` = gzip NBT。用 MC 自带 `NbtIo.readCompressed(Path)` 读顶层：
  ```
  Root { Metadata{...}, Regions{ <name>{ Position, Size, BlockStatePalette[], BlockStates(long[]) } } }
  ```
- 关键：自己实现 `BlockStates` long[] 的位解包：
  - `bits = max(2, 32 - numberOfLeadingZeros(paletteSize - 1))`
  - 每个 long 装 64/bits 个条目，遍历顺序 x→z→y（y 最内层）
  - 对区域 Size 可能为负数做归一化
- 解出的相对坐标 + Region.Position + 玩家指定的 origin → 绝对 BlockPos
- **origin 来源**：方案 B 拿不到运行时 origin，由 GUI 里玩家手动输入或"以玩家当前位置为原点"。

### 统一接口
两套实现都产出 `Blueprint`，下游透明。GUI 提供两个入口：
- "使用当前投影"（仅 Litematica 在场时可用）
- "从文件加载..."（文件选择 + origin 输入）

## 5. 取材引擎

### ChestScanner
- 扫描玩家周围 `config.scanRadius`（默认 32，可配）内的所有带 `World.INVENTORY` 的方块实体：`ChestBlockEntity`、`BarrelBlockEntity`、`ShulkerBoxBlockEntity`、`DoubleChest`。
- 输出 `List<ChestInfo>`，每个含 BlockPos + 当前物品快照。
- 通过 `BuildBotConfig.excludedChests`（持久化坐标集合）过滤被排除的箱子。

### MaterialGatherer
- 输入：Blueprint + 已扫描的可用箱子列表。
- 步骤：
  1. 计算 `materialRequirements`（每种 Item → 需求量）。
  2. 遍历可用箱子，统计每种 Item 总可用量。
  3. 若任意 Item 可用量 < 需求量 → **中止并报告缺口**（GUI 显示缺什么、缺多少），不开始建造。
  4. 否则执行取材：按 Item 遍历箱子，从 `Inventory.setStack` 取出 ItemStack，加入 `MaterialPool`，直到满足需求。
- **副作用**：直接修改箱子 inventory（玩家能看到材料被拿走）。单人世界里无并发问题。

## 6. 建造引擎

### BuildTask（一次建造任务的状态）
```java
class BuildTask {
    Blueprint blueprint;
    MaterialPool pool;
    int cursor;                  // 当前推进到的 placement 索引
    Status status;               // IDLE/RUNNING/PAUSED/DONE/FAILED
    List<String> problems;       // 缺口、未知方块等
}
```

### 执行顺序
- placements 按 `(y 升序, x, z)` 排序——从下往上建，避免悬浮方块掉落、避免遮挡后续操作。
- 多 sub-region 时合并到一个 list 统一排序。

### 等价替代（SubstitutionRules）
- 内置一份 `Item → Set<Item>` 替代映射，默认覆盖常见等价类：
  - 木板类：oak/spruce/birch/jungle/acacia/dark_oak/mangrove/cherry..._planks 互通
  - 原木类同理
  - 石头类：stone/cobblestone/deepslate 当"石头"用（保守，可配）
- 规则可在配置文件里覆盖/扩展。
- 匹配逻辑：蓝图要 `Item X`，pool 没有 X，就查 X 的等价集合里 pool 有哪个，用之；都没有 → 该格跳过并记录。

### 清理原位
- 到达一个 `worldPos` 时先查当前 `world.getBlockState(worldPos)`：
  - 空气 / 可替换（草、雪、花等 `replaceable=true`）→ 直接放。
  - 与目标相同 → 跳过（已对）。
  - 其他非空 → **拆除**（setBlock(AIR)），然后放置。拆除掉落物正常生成（玩家可捡回）。

### 限速状态机
- 订阅 `ServerTickEvents.END_SERVER_TICK`。
- 每 tick 处理 `config.blocksPerTick`（默认 16）个 placement。
- 每次处理：查 pool 有料 → 替代匹配 → 清理 → 放置 → 推进 cursor。
- 池空且还有未放置项 → status=FAILED，记录"材料耗尽"。
- cursor 走完 → status=DONE。
- 玩家可在 GUI 点暂停/恢复/取消。

## 7. GUI

### BuildBotScreen（主面板，按键打开）
- 按键绑定（默认 `B`，可配）打开。
- 元素：
  - 蓝图来源：[使用当前投影] / [从文件加载...] 两个按钮 + 蓝图信息预览（名、尺寸、方块数）。
  - 原点：自动（投影模式）/ 手动输入 xyz（文件模式）。
  - 箱子：[扫描箱子] 按钮 + 扫描结果列表（可勾选/取消）+ [排除选中]。
  - 材料：预览需求 vs 可用，缺口高亮。
  - 执行：[开始建造] / [暂停] / [恢复] / [取消]。
  - 进度：当前 cursor / 总数 进度条。

### ChestPickerScreen
- 扫描后弹出，列出所有箱子（坐标 + 物品概览），勾选参与取材的。

## 8. 错误处理
- 蓝图解析失败（文件损坏/Litematica 不可用）→ GUI 提示，不崩。
- 材料缺口 → 建造前中止，列出缺口。
- 放置失败（区块未加载/被保护 mod 拦截）→ 跳过该格并记录，继续。
- 整个流水线在任何阶段失败都保证世界状态一致（不半建造），且可从 cursor 恢复。

## 9. 配置（BuildBotConfig）
持久化到 `config/buildbot.json`：
- `scanRadius`（默认 32）
- `blocksPerTick`（默认 16）
- `excludedChests`（List<BlockPos>）
- `substitutionRules`（自定义等价类，覆盖/追加默认）
- `requirementStrict`（是否严格按蓝图，默认 false=允许替代）
- `clearExisting`（是否清理原位，默认 true）

## 10. 测试策略
- **NbtBlueprintParser 单测（重点）**：用已知小蓝图（如 3×3 石墙）验证 long[] 解包、负 Size、多 region 正确性。对照 Litemapy（Python）结果交叉验证。
- **MaterialPool 单测**：consume/add 边界。
- **SubstitutionRules 单测**：等价匹配逻辑。
- 手测：游戏内放一箱石头 + 一个小投影 → 触发 → 验证建筑建成、箱子变空、缺口正确报告。
- 手测：清理原位（已有泥土的地基上建造）。

## 11. 版本适配备忘
- 初始目标 MC 26.1（与 Steve 对齐，便于复用经验）。
- Litematica 在 26.1 有 Forgematica/官方构建可用。
- 升 26.2 时：Fabric API / Yarn 跟版、Litematica 26.2 构建已存在、mod 代码主体不变（无破坏性 API）。作为后续任务，不阻塞首版。
