# BuildBot 实现计划

> **面向 AI 代理的工作者：** 必需子技能：使用 superpowers:subagent-driven-development（推荐）或 superpowers:executing-plans 逐任务实现此计划。步骤使用复选框（`- [ ]`）语法来跟踪进度。

**目标：** 一个 Fabric 客户端 mod，读取玩家当前 Litematica 投影或 `.litematica` 文件，自动从附近箱子取材，按蓝图逐格自动建造。

**架构：** GUI 触发 → 三段流水线：(1) 蓝图数据层（统一 `Blueprint` 接口，Litematica 运行时适配器 + NBT 文件解析器两套实现）；(2) 取材引擎（扫描箱子 + 排除 + 取出到虚拟材料池）；(3) 建造引擎（限速状态机，等价替代 + 清理原位）。单人世界为主，客户端 = integrated server 同 JVM，无需网络包。

**技术栈：** Fabric Loader 0.18.4 + Fabric API（26.1.x），Minecraft 26.1.2，**Mojang 官方 mappings**（非 Yarn），**Java 25**，Gradle 9.4.0 + **Loom 1.15**（插件 ID `net.fabricmc.fabric-loom`），JUnit 5。可选运行时依赖 Litematica（26.1）。

> **⚠️ 全局类名映射（26.1 用 Mojang 官方名，非 yarn）**：本计划早先基于 Yarn 编写，下方代码块中的 yarn 风格类名需按下表替换。后续任务代码块保留原 yarn 写法以便对照阅读，**实现者必须用 Mojang 名**。
>
> | Yarn（旧） | Mojang 官方（26.1 实际用） |
> |---|---|
> | `net.minecraft.util.Identifier` | `net.minecraft.resources.ResourceLocation` |
> | `net.minecraft.util.math.BlockPos` | `net.minecraft.core.BlockPos` |
> | `net.minecraft.block.BlockState` | `net.minecraft.world.level.block.state.BlockState` |
> | `net.minecraft.block.Blocks` | `net.minecraft.world.level.block.Blocks` |
> | `net.minecraft.client.MinecraftClient` | `net.minecraft.client.Minecraft` |
> | `net.minecraft.client.gui.screen.Screen` | `net.minecraft.client.gui.screens.Screen` |
> | `net.minecraft.client.gui.widget.ButtonWidget` | `net.minecraft.client.gui.components.Button` |
> | `net.minecraft.client.gui.DrawContext` | `net.minecraft.client.gui.GuiGraphics` |
> | `net.minecraft.client.option.KeyBinding` | `net.minecraft.client.KeyMapping` |
> | `net.minecraft.inventory.Inventory` | `net.minecraft.world.Container` |
> | `net.minecraft.block.entity.BlockEntity` | `net.minecraft.world.level.block.entity.BlockEntity` |
> | `net.minecraft.block.entity.ChestBlockEntity` | `net.minecraft.world.level.block.entity.ChestBlockEntity` |
> | `net.minecraft.server.integrated.IntegratedServer` | `net.minecraft.client.server.IntegratedServer` |
> | `net.minecraft.nbt.NbtCompound/NbtList/NbtLongArray/NbtElement` | `net.minecraft.nbt.CompoundTag/ListTag/LongArrayTag/Tag` |
> | `net.minecraft.registry.Registries` / `Registry` | `net.minecraft.core.registries.BuiltInRegistries` / `Registry` |
> | `net.minecraft.world.World` | `net.minecraft.world.level.Level` |
> | `net.minecraft.item.Item/Items/ItemStack` | `net.minecraft.world.item.Item/Items/ItemStack` |
> | `net.minecraft.text.Text` | `net.minecraft.network.chat.Component` |
> | `Block.NOTIFY_ALL` | `Block.UPDATE_ALL` |
> | `world.setBlockState` / `world.getBlockState` | `level.setBlock` / `level.getBlockState` |
> | `inv.getStack(i)/setStack(i)/size()` | `container.getItem(i)/setItem(i)/getContainerSize()` |
> | `stack.copyWithCount(n)` | `stack.copyWithCount(n)`（同名，仍存在）|
> | `fabric.mod.json` deps `fabric-api` | 不变（26.1 起 `fabric` ID 已移除，必须 `fabric-api`）|
>
> 遇到表中未列的类名，去 https://linkie.shedaniel.dev 或对应 NeoForge 文档查 yarn→Mojang 映射（26.1 Mojang 名与 NeoForge 高度一致，可参考 sibling 的 Steve mod 源码 `C:/Users/xw130/Desktop/mcmod/Steve/src/main/java/`）。

---

## 文件结构

```
BuildBot/
├── build.gradle                          # Gradle 构建脚本（Loom 插件 + 依赖）
├── settings.gradle                       # 根项目名
├── gradle.properties                     # 版本变量
├── gradle/wrapper/gradle-wrapper.properties
├── gradlew / gradlew.bat
├── src/main/java/com/buildbot/
│   ├── BuildBotMod.java                  # ModInitializer 入口；注册按键、命令、tick 事件
│   ├── blueprint/
│   │   ├── Blueprint.java                # 数据层统一接口
│   │   ├── BlockPlacement.java           # record(worldPos, target)
│   │   ├── LitematicaAdapter.java        # 方案A：读当前投影（反射检测 + 内部类调用）
│   │   └── NbtBlueprintParser.java       # 方案B：解析 .litematica gzip NBT + long[] 解包
│   ├── material/
│   │   ├── MaterialPool.java             # 虚拟材料池 Map<Item,Integer>
│   │   ├── ChestScanner.java             # 扫描半径内 BlockEntity + 排除过滤
│   │   └── MaterialGatherer.java         # 统计需求 + 校验缺口 + 取材
│   ├── build/
│   │   ├── BuildTask.java                # 一次建造任务的状态（cursor/status/problems）
│   │   ├── BuildEngine.java              # tick 驱动的限速状态机
│   │   └── SubstitutionRules.java        # 等价替代规则（默认 + 配置覆盖）
│   ├── ui/
│   │   ├── BuildBotScreen.java           # 主 GUI 面板
│   │   └── ChestPickerScreen.java        # 箱子勾选/排除子屏
│   ├── command/
│   │   └── BuildBotCommands.java         # 命令后备（/buildbot start/pause/cancel）
│   ├── client/
│   │   ├── ClientInit.java               # ClientModInitializer + 按键绑定 + Screen 打开
│   │   └── BuildBotKeyBindings.java      # 按键注册（默认 B）
│   └── config/
│       └── BuildBotConfig.java           # 持久化 config/buildbot.json
├── src/main/resources/
│   ├── fabric.mod.json                   # mod 元数据 + 依赖（Litematica 为 recommends）
│   └── assets/buildbot/lang/en_us.json
└── src/test/java/com/buildbot/
    ├── blueprint/NbtBlueprintParserTest.java   # long[] 解包、负 Size、多 region
    ├── material/MaterialPoolTest.java
    └── build/SubstitutionRulesTest.java
```

**职责边界：** 每个文件单一职责。`Blueprint` 接口隔离数据源；`MaterialPool` 是无实体 bot 的核心抽象；`BuildEngine` 只消费 `Blueprint` + `MaterialPool`，不关心数据来源；UI 与逻辑解耦，命令是 UI 的简化后备。

---

## 任务 1：项目脚手架（Fabric 26.1 + Loom 1.15）

> **技术基础已据官方文档核实**（docs.fabricmc.net/develop/porting + 2026-03-14 博客）：
> - Gradle 9.4.0、Loom 1.15（插件 ID `net.fabricmc.fabric-loom`）、Java 25
> - **Mojang 官方 mappings**（非 Yarn），Loom 不再 remap
> - `implementation`/`compileOnly` 替代 `modImplementation`/`modCompileOnly`，产物是普通 `jar`
> - Java 25 路径：`C:/Users/xw130/.devtools/jdk-25.0.3+9`（已确认本机存在）

**文件：**
- 创建：`BuildBot/settings.gradle`
- 创建：`BuildBot/gradle.properties`
- 创建：`BuildBot/build.gradle`
- 创建：`BuildBot/gradle/wrapper/gradle-wrapper.properties`
- 创建：`BuildBot/gradlew`、`BuildBot/gradlew.bat`、`BuildBot/gradle/wrapper/gradle-wrapper.jar`（从 Steve 复制，但 wrapper properties 改 Gradle 9.4.0）
- 创建：`BuildBot/src/main/resources/fabric.mod.json`
- 创建：`BuildBot/src/main/resources/assets/buildbot/lang/en_us.json`
- 创建：`BuildBot/src/main/java/com/buildbot/BuildBotMod.java`
- 创建：`BuildBot/src/main/java/com/buildbot/client/ClientInit.java`

- [ ] **步骤 1：创建 settings.gradle（用新插件 ID + 指定 Loom 版本）**

```gradle
pluginManagement {
    repositories {
        maven { url = 'https://maven.fabricmc.net/' }
        gradlePluginPortal()
        mavenCentral()
    }
    // 26.1 起 Loom 插件解析方式
    plugins {
        id 'net.fabricmc.fabric-loom' version '1.15'
    }
}

rootProject.name = 'BuildBot'
```

- [ ] **步骤 2：创建 gradle.properties**

```properties
org.gradle.jvmargs=-Xmx2G
org.gradle.daemon=false
org.gradle.caching=true

# 强制 Gradle 用本机 JDK 25（Loom 1.15 要求）
org.gradle.java.installations.paths=C:/Users/xw130/.devtools/jdk-25.0.3+9

# Minecraft / Fabric — 精确版本见下，须与 maven.fabricmc.net 实际产物核对
minecraft_version=26.1.2
loader_version=0.18.4
fabric_version=0.154.0+26.1.2

# Mod 元数据
mod_version=0.1.0
maven_group=com.buildbot
archives_base_name=buildbot
```

> ⚠️ `fabric_version` 是示例值。执行步骤 7 编译若报"找不到 fabric-api 版本"，去 https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/ 取最新的 `26.1.x` 目录名回填。`loader_version` 同理查 https://maven.fabricmc.net/net/fabricmc/fabric-loader/。

- [ ] **步骤 3：创建 build.gradle（26.1 配置：Mojang mappings、Loom 不 remap）**

```gradle
plugins {
    id 'net.fabricmc.fabric-loom' version '1.15'
    id 'java'
}

version = project.mod_version
group = project.maven_group

base {
    archivesName = project.archives_base_name
}

// 26.1：Loom 用 Mojang 官方 mappings，不再需要 yarn 依赖
// loom {} 块配置（如需要 split client/server source set）

repositories {
    mavenCentral()
    maven { url = 'https://maven.fabricmc.net/' }
    maven { url = 'https://api.modrinth.com/maven' }   // Litematica / malilib
}

dependencies {
    minecraft "com.mojang:minecraft:${project.minecraft_version}"
    // 26.1：mappings 改用 Mojang 官方（Loom 1.15 内置，无需显式 mappings 依赖）
    modImplementation "net.fabricmc:fabric-loader:${project.loader_version}"
    modImplementation "net.fabricmc.fabric-api:fabric-api:${project.fabric_version}"

    // Litematica + malilib：compileOnly（不打包进 jar），运行时玩家自行安装。
    // 26.1 注意：Litematica 的 26.1 构建必须也是 Mojang mappings 才能直接 import；
    // 若它是 yarn-typed 的，则改为纯反射访问（任务 5 的 LitematicaAdapter 本来就用反射，不直接 import，故不受影响）。
    // 此处先注释掉，编译需要 Litematica 类时再按实际坐标启用：
    // compileOnly "maven.modrinth:litematica:<实际26.1版本>"
    // compileOnly "maven.modrinth:malilib:<实际26.1版本>"
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
    withSourcesJar()
}

processResources {
    inputs.property "version", project.version
    filesMatching("fabric.mod.json") {
        expand "version": project.version
    }
}

tasks.named('test') {
    useJUnitPlatform()
}

dependencies {
    testImplementation 'org.junit.jupiter:junit-jupiter:5.10.2'
}
```

> **注意 `modImplementation` vs `implementation`：** 26.1 Loom 文档表明对 loader/fabric-api 仍接受 `modImplementation`（Loom 内部处理），但对普通库依赖用 `implementation`。Litematica 因为只在 LitematicaAdapter 里用反射访问（不直接 import 其类），所以**根本不需要 compileOnly 依赖它**——这反而避免了 mappings 冲突。任务 5 的实现已据此设计。

- [ ] **步骤 4：复制 gradle wrapper 并改 Gradle 版本为 9.4.0**

```bash
cd "C:/Users/xw130/Desktop/mcmod"
cp Steve/gradlew BuildBot/gradlew
cp Steve/gradlew.bat BuildBot/gradlew.bat
mkdir -p BuildBot/gradle/wrapper
cp Steve/gradle/wrapper/gradle-wrapper.jar BuildBot/gradle/wrapper/gradle-wrapper.jar
```

然后创建 `BuildBot/gradle/wrapper/gradle-wrapper.properties`（注意 distributionUrl 改 9.4.0）：

```properties
distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionUrl=https\://services.gradle.org/distributions/gradle-9.4.0-bin.zip
networkTimeout=10000
validateDistributionUrl=true
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
```

- [ ] **步骤 5：创建 fabric.mod.json（26.1：依赖 fabric-api，Java 25）**

`BuildBot/src/main/resources/fabric.mod.json`：

```json
{
  "schemaVersion": 1,
  "id": "buildbot",
  "version": "${version}",
  "name": "BuildBot",
  "description": "Auto-gather materials from chests and build from your Litematica projection.",
  "authors": ["xw130"],
  "license": "MIT",
  "environment": "client",
  "entrypoints": {
    "main": ["com.buildbot.BuildBotMod"],
    "client": ["com.buildbot.client.ClientInit"]
  },
  "depends": {
    "fabricloader": ">=0.18.0",
    "minecraft": "~26.1",
    "java": ">=25",
    "fabric-api": "*"
  },
  "recommends": {
    "litematica": "*"
  }
}
```

- [ ] **步骤 6：创建语言文件**

`BuildBot/src/main/resources/assets/buildbot/lang/en_us.json`：

```json
{
  "key.buildbot.open": "Open BuildBot",
  "gui.buildbot.title": "BuildBot",
  "gui.buildbot.source.projection": "Use Current Projection",
  "gui.buildbot.source.file": "Load from File...",
  "gui.buildbot.scan": "Scan Chests",
  "gui.buildbot.start": "Start Build",
  "gui.buildbot.pause": "Pause",
  "gui.buildbot.resume": "Resume",
  "gui.buildbot.cancel": "Cancel"
}
```

- [ ] **步骤 7：创建最小入口类（占位以让项目能编译）**

`BuildBot/src/main/java/com/buildbot/BuildBotMod.java`：

```java
package com.buildbot;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BuildBotMod implements ModInitializer {
    public static final String MOD_ID = "buildbot";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("[BuildBot] Initializing (server side no-op; logic runs client-side).");
    }
}
```

`BuildBot/src/main/java/com/buildbot/client/ClientInit.java`：

```java
package com.buildbot.client;

import net.fabricmc.api.ClientModInitializer;

public class ClientInit implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        // 任务 11 接入按键绑定与 Screen。
    }
}
```

- [ ] **步骤 8：验证 Gradle 项目能 resolve + 编译**

> ⚠️ 当前默认 JAVA_HOME 指向 JDK 21，必须用 JDK 25 跑 Gradle。两种办法任选其一：
> - 临时设环境变量：`JAVA_HOME=C:/Users/xw130/.devtools/jdk-25.0.3+9`
> - 或 gradle.properties 里的 `org.gradle.java.installations.paths` + toolchain（已在步骤 2/3 配）

运行（用 JDK 25）：
```bash
cd "C:/Users/xw130/Desktop/mcmod/BuildBot"
JAVA_HOME="C:/Users/xw130/.devtools/jdk-25.0.3+9" ./gradlew --version
```
预期：打印 Gradle 9.4.0 + JVM 25。

运行：
```bash
JAVA_HOME="C:/Users/xw130/.devtools/jdk-25.0.3+9" ./gradlew compileJava
```
预期：BUILD SUCCESSFUL。

**常见错误处理：**
- `Could not find fabric-api:...` → gradle.properties 的 `fabric_version` 不对，去 maven.fabricmc.net 查实际 26.1.x 版本回填。
- `Unsupported class file major version` → JDK 没用 25，检查 JAVA_HOME。
- `Could not find plugin net.fabricmc.fabric-loom:1.15` → 去https://maven.fabricmc.net/net/fabricmc/fabric-loom/fabric-loom.gradle.plugin/ 查实际最新版本号（可能比 1.15 新），回填 settings.gradle 和 build.gradle。

- [ ] **步骤 9：初始化 git + 首次 commit**

```bash
cd "C:/Users/xw130/Desktop/mcmod/BuildBot"
git init
printf ".gradle/\nbuild/\nrun/\n*.jar\n!\gradlew\n!\gradlew.bat\n!\gradle/wrapper/\nfabric.properties\n" > .gitignore
git add .
git commit -m "chore: scaffold Fabric 26.1 + Loom 1.15 project for BuildBot"
```

---

## 任务 2：核心数据结构（Blueprint + BlockPlacement）

**文件：**
- 创建：`src/main/java/com/buildbot/blueprint/BlockPlacement.java`
- 创建：`src/main/java/com/buildbot/blueprint/Blueprint.java`

- [ ] **步骤 1：创建 BlockPlacement record**

```java
package com.buildbot.blueprint;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

/**
 * 一个需要放置的方块：世界绝对坐标 + 目标方块状态。
 * 所有蓝图数据源的最终统一形态。
 */
public record BlockPlacement(BlockPos worldPos, BlockState target) {
}
```

- [ ] **步骤 2：创建 Blueprint 接口**

```java
package com.buildbot.blueprint;

import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 蓝图数据层统一接口。两套实现（Litematica 适配器、NBT 解析器）都产出此接口。
 * 下游取材/建造引擎只依赖此接口，不关心数据来源。
 */
public interface Blueprint {
    /** 蓝图名（文件名或 Litematica placement 名）。 */
    String name();

    /** 世界绝对原点。Litematica 模式为运行时 origin；文件模式为玩家指定坐标。 */
    BlockPos origin();

    /** 所有需放置的方块（已换算成绝对坐标，已剔除空气）。 */
    List<BlockPlacement> placements();

    /** 材料需求统计：每种物品 -> 数量。默认从 placements 派生。 */
    default Map<Item, Integer> materialRequirements() {
        return placements().stream()
                .map(p -> p.target().getBlock().asItem())
                .filter(item -> item != Items.AIR)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.summingInt(i -> 1)));
    }
}
```

- [ ] **步骤 3：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。

- [ ] **步骤 4：Commit**

```bash
git add src/main/java/com/buildbot/blueprint/
git commit -m "feat(blueprint): add Blueprint interface and BlockPlacement record"
```

---

## 任务 3：MaterialPool（虚拟材料池）

**文件：**
- 创建：`src/main/java/com/buildbot/material/MaterialPool.java`
- 测试：`src/test/java/com/buildbot/material/MaterialPoolTest.java`

- [ ] **步骤 1：编写失败测试**

`src/test/java/com/buildbot/material/MaterialPoolTest.java`：

```java
package com.buildbot.material;

import net.minecraft.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaterialPoolTest {

    @Test
    void addAccumulatesCount() {
        MaterialPool pool = new MaterialPool();
        pool.add(Items.STONE, 32);
        pool.add(Items.STONE, 16);
        assertEquals(48, pool.available(Items.STONE));
    }

    @Test
    void consumeSucceedsWhenEnough() {
        MaterialPool pool = new MaterialPool();
        pool.add(Items.OAK_PLANKS, 10);
        assertTrue(pool.consume(Items.OAK_PLANKS, 4));
        assertEquals(6, pool.available(Items.OAK_PLANKS));
    }

    @Test
    void consumeFailsAndDoesNotMutateWhenInsufficient() {
        MaterialPool pool = new MaterialPool();
        pool.add(Items.OAK_PLANKS, 3);
        assertFalse(pool.consume(Items.OAK_PLANKS, 5));
        assertEquals(3, pool.available(Items.OAK_PLANKS));
    }

    @Test
    void consumeUnknownItemFails() {
        MaterialPool pool = new MaterialPool();
        assertFalse(pool.consume(Items.DIRT, 1));
    }
}
```

- [ ] **步骤 2：运行测试验证失败**

运行：`./gradlew test`
预期：编译失败（`MaterialPool` 不存在）。

- [ ] **步骤 3：实现 MaterialPool**

`src/main/java/com/buildbot/material/MaterialPool.java`：

```java
package com.buildbot.material;

import net.minecraft.item.Item;

import java.util.HashMap;
import java.util.Map;

/**
 * 无实体 bot 的核心抽象：bot 持有的虚拟材料池。
 * 取材引擎从箱子拽物品到这里；建造引擎从这里取材料放置。
 * 单人世界无并发，用普通 HashMap 即可。
 */
public class MaterialPool {
    private final Map<Item, Integer> available = new HashMap<>();

    public void add(Item item, int count) {
        if (count <= 0) return;
        available.merge(item, count, Integer::sum);
    }

    public int available(Item item) {
        return available.getOrDefault(item, 0);
    }

    /** 尝试消耗 count 个 item。不足则不修改并返回 false。 */
    public boolean consume(Item item, int count) {
        if (count <= 0) return true;
        int have = available(item);
        if (have < count) return false;
        int left = have - count;
        if (left == 0) available.remove(item);
        else available.put(item, left);
        return true;
    }

    public Map<Item, Integer> snapshot() {
        return Map.copyOf(available);
    }
}
```

- [ ] **步骤 4：运行测试验证通过**

运行：`./gradlew test`
预期：4 个测试全部 PASS。

> ⚠️ 如果测试因 `Items.STONE` 需要静态初始化 Minecraft 注册表而失败，需在 `build.gradle` 的 `test` 块加 `systemProperty 'fabric.log.level', 'WARN'` 并启用 loom 的 test runtime：把 test 依赖改为
> `testImplementation 'org.junit.jupiter:junit-jupiter:5.10.2'`，并在 `test { useJUnitPlatform() }` 内加 `forkEvery = 1`。loom 默认会让 yarn-mapped 类在 test classpath 可用。若仍报 `Registry` 未初始化，把测试改为用 `null` Item 占位验证池逻辑（纯计数），把涉及真实 `Items.*` 的验证推迟到游戏内手测。**决策：如果单元测试环境跑不起来 MC 类，立刻回退到用 `Object` 做 key 的纯逻辑版本测试（见下方回退实现）。**

**回退实现（若 MC 类无法在 JUnit 启动）：**

把 `MaterialPool` 改成泛型纯逻辑类，不依赖 `Item`：

```java
public class MaterialPool<T> {
    private final Map<T, Integer> available = new HashMap<>();
    public void add(T item, int count) { if (count <= 0) return; available.merge(item, count, Integer::sum); }
    public int available(T item) { return available.getOrDefault(item, 0); }
    public boolean consume(T item, int count) {
        if (count <= 0) return true;
        int have = available(item);
        if (have < count) return false;
        int left = have - count;
        if (left == 0) available.remove(item); else available.put(item, left);
        return true;
    }
    public Map<T, Integer> snapshot() { return Map.copyOf(available); }
}
```

测试用 `String` 当 key。运行时再用 `MaterialPool<Item>`。

- [ ] **步骤 5：Commit**

```bash
git add src/main/java/com/buildbot/material/MaterialPool.java src/test/java/com/buildbot/material/MaterialPoolTest.java
git commit -m "feat(material): add MaterialPool with TDD coverage"
```

---

## 任务 4：NbtBlueprintParser（TDD 重点）

这是数据层方案 B，也是最具技术风险的部分（long[] 位解包）。严格 TDD。

**文件：**
- 创建：`src/main/java/com/buildbot/blueprint/NbtBlueprintParser.java`
- 测试：`src/test/java/com/buildbot/blueprint/NbtBlueprintParserTest.java`

- [ ] **步骤 1：把位解包逻辑抽成纯函数，先测它**

位解包与 MC 类无关（只是 long[] + bits + index 算术），单独抽出可纯 JUnit 测试。

`src/main/java/com/buildbot/blueprint/BitArray.java`：

```java
package com.buildbot.blueprint;

/**
 * Litematica BlockStates long[] 的位解包器。
 * 每个条目占 bits 位，紧密打包进 long 数组，每 long 从低位开始装。
 * 与 Litematica LitematicaBitArray 对齐。
 */
public final class BitArray {
    private BitArray() {}

    /** 根据 palette 大小算每条目位数（最少 2）。 */
    public static int bitsPerEntry(int paletteSize) {
        if (paletteSize <= 1) return 1;
        return Math.max(2, 32 - Integer.numberOfLeadingZeros(paletteSize - 1));
    }

    /**
     * 从 packed long[] 取第 index 个条目。
     * @param bits 每条目位数
     */
    public static int get(long[] data, int bits, int index) {
        long bitIndex = (long) index * bits;
        int startLong = (int) (bitIndex / 64);
        int startOffset = (int) (bitIndex % 64);
        long value = (data[startLong] >>> startOffset) & ((1L << bits) - 1L);
        int endOffset = startOffset + bits;
        if (endOffset > 64 && startLong + 1 < data.length) {
            value |= (data[startLong + 1] << (64 - startOffset)) & ((1L << bits) - 1L);
        }
        return (int) value;
    }
}
```

- [ ] **步骤 2：编写 BitArray 失败测试**

`src/test/java/com/buildbot/blueprint/BitArrayTest.java`：

```java
package com.buildbot.blueprint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BitArrayTest {

    @Test
    void bitsPerEntryMinTwo() {
        assertEquals(2, BitArray.bitsPerEntry(1));
        assertEquals(2, BitArray.bitsPerEntry(2));
        assertEquals(2, BitArray.bitsPerEntry(4));
        assertEquals(3, BitArray.bitsPerEntry(5));
        assertEquals(4, BitArray.bitsPerEntry(16));
    }

    @Test
    void singleLongHoldsManyEntries() {
        // bits=2, 32 entries fit in one long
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
        // bits=5, entries 12 and 13 跨越 long 边界
        long[] data = new long[2];
        writeBits(data, 5, 12, 17);   // 17 = 10001
        assertEquals(17, BitArray.get(data, 5, 12));
    }

    /** 辅助：向 data 写入 index 处的 value（与 get 对称，供测试构造数据）。 */
    private static void writeBits(long[] data, int bits, int index, int value) {
        long bitIndex = (long) index * bits;
        int startLong = (int) (bitIndex / 64);
        int startOffset = (int) (bitIndex % 64);
        long mask = ((1L << bits) - 1L);
        data[startLong] |= ((long) value & mask) << startOffset;
        int endOffset = startOffset + bits;
        if (endOffset > 64 && startLong + 1 < data.length) {
            data[startLong + 1] |= ((long) value & mask) >>> (64 - startOffset);
        }
    }
}
```

- [ ] **步骤 3：运行测试验证通过**

运行：`./gradlew test --tests BitArrayTest`
预期：3 个测试 PASS。

- [ ] **步骤 4：实现 NbtBlueprintParser**

`src/main/java/com/buildbot/blueprint/NbtBlueprintParser.java`：

```java
package com.buildbot.blueprint;

import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtLongArray;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 解析 .litematica 文件（gzip NBT）为 Blueprint。
 * 不依赖 Litematica mod，纯服务端可运行。
 *
 * 文件结构：
 * Root { Metadata, Regions { <name> { Position, Size, BlockStatePalette[], BlockStates(long[]) } } }
 *
 * 注意：本类在客户端 integrated server 同 JVM 运行，但用到的都是 MC 原生类（NbtIo/Registries）。
 */
public class NbtBlueprintParser {

    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/NbtParser");

    /** 从已读入的 NBT 根 compound 构造 Blueprint。 */
    public static Blueprint parse(NbtCompound root, BlockPos origin, String name) {
        List<BlockPlacement> out = new ArrayList<>();
        NbtCompound regions = root.getCompound("Regions");
        for (String regionName : regions.getKeys()) {
            NbtCompound region = regions.getCompound(regionName);
            parseRegion(region, origin, out);
        }
        return new ParsedBlueprint(name, origin, out);
    }

    private static void parseRegion(NbtCompound region, BlockPos origin, List<BlockPlacement> out) {
        NbtCompound pos = region.getCompound("Position");
        NbtCompound size = region.getCompound("Size");
        int offX = pos.getInt("x"), offY = pos.getInt("y"), offZ = pos.getInt("z");
        int szX = size.getInt("x"), szY = size.getInt("y"), szZ = size.getInt("z");

        // 归一化负 Size：min 为起点，abs 为长度
        int minX = Math.min(0, szX), lenX = Math.abs(szX);
        int minY = Math.min(0, szY), lenY = Math.abs(szY);
        int minZ = Math.min(0, szZ), lenZ = Math.abs(szZ);

        NbtList paletteList = region.getList("BlockStatePalette", NbtElement.COMPOUND_TYPE);
        BlockState[] palette = new BlockState[paletteList.size()];
        for (int i = 0; i < paletteList.size(); i++) {
            palette[i] = readBlockState(paletteList.getCompound(i));
        }

        long[] packed = ((NbtLongArray) region.get("BlockStates")).getLongArray().toArray();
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

    private static BlockState readBlockState(NbtCompound tag) {
        String name = tag.getString("Name");
        Optional<BlockState> state = Registry.BLOCK.getOrEmpty(
                net.minecraft.util.Identifier.tryParse(name))
                .map(b -> b.getDefaultState());
        if (state.isEmpty()) {
            LOGGER.warn("Unknown block in palette: {}", name);
            return null;
        }
        // 属性（Properties）解析为简化处理：本期只用默认状态。
        // Litematica 蓝图通常带朝向属性；如需精确还原，后续任务扩展 parseProperties。
        return state.get();
    }

    /** Blueprint 的简单实现。 */
    private record ParsedBlueprint(String name, BlockPos origin, List<BlockPlacement> placements)
            implements Blueprint {
        @Override public String name() { return name; }
        @Override public BlockPos origin() { return origin; }
        @Override public List<BlockPlacement> placements() { return placements; }
    }
}
```

> ⚠️ Yarn mapping 在不同版本里 `Identifier` 可能是 `net.minecraft.util.Identifier`（老 yarn）或 `net.minecraft.util.Identifier`（同）。若编译报 `Identifier` 找不到，去 https://linkie.shedaniel.dev 查 26.1 yarn 对应的 `ResourceLocation`/`Identifier` 类名。同理 `Registry`/`Registries`、`NbtLongArray.getLongArray()` 的方法名按 yarn 调整。这是 Fabric 开发常态，**遇到映射问题查 linkie 即可**。

- [ ] **步骤 5：编写 NbtBlueprintParser 端到端测试（构造小蓝图 NBT）**

`src/test/java/com/buildbot/blueprint/NbtBlueprintParserTest.java`：

```java
package com.buildbot.blueprint;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NbtBlueprintParserTest {

    /**
     * 构造一个 1x1x2（两格石头）的最小蓝图，验证整条解析链路。
     * 因依赖 MC 类，此测试可能需在 loom test 环境运行；若跑不起来则跳过并标注手测。
     */
    @Test
    void parseMinimalTwoStoneBlocks() {
        NbtCompound root = new NbtCompound();
        NbtCompound regions = new NbtCompound();
        NbtCompound region = new NbtCompound();

        NbtCompound pos = new NbtCompound();
        pos.putInt("x", 0); pos.putInt("y", 0); pos.putInt("z", 0);
        region.put("Position", pos);

        NbtCompound size = new NbtCompound();
        size.putInt("x", 1); size.putInt("y", 2); size.putInt("z", 1);
        region.put("Size", size);

        // palette: [air, stone]
        net.minecraft.nbt.NbtList palette = new net.minecraft.nbt.NbtList();
        NbtCompound air = new NbtCompound(); air.putString("Name", "minecraft:air"); palette.add(air);
        NbtCompound stone = new NbtCompound(); stone.putString("Name", "minecraft:stone"); palette.add(stone);
        region.put("BlockStatePalette", palette);

        // 2 entries, palette size 2 -> bits=2. 两格石头 = index value 1,1.
        long[] packed = new long[1];
        packed[0] = (1L) | (1L << 2);  // entry0=1, entry1=1
        region.put("BlockStates", new net.minecraft.nbt.NbtLongArray(packed));

        regions.put("r1", region);
        root.put("Regions", regions);

        Blueprint bp = NbtBlueprintParser.parse(root, new BlockPos(100, 64, 100), "test");
        assertEquals(2, bp.placements().size());
        assertTrue(bp.placements().stream().allMatch(p -> p.worldPos().getX() == 100));
    }
}
```

- [ ] **步骤 6：运行测试**

运行：`./gradlew test`
预期：BitArray 3 个 PASS。NbtBlueprintParser 测试若 MC 注册表能在 loom test 启动则 PASS，否则记录为"待手测"并在 commit 信息注明。

- [ ] **步骤 7：Commit**

```bash
git add src/main/java/com/buildbot/blueprint/BitArray.java \
        src/main/java/com/buildbot/blueprint/NbtBlueprintParser.java \
        src/test/java/com/buildbot/blueprint/
git commit -m "feat(blueprint): NBT .litematica parser with bit-array unpacking (TDD)"
```

---

## 任务 5：LitematicaAdapter（方案 A，读当前投影）

**文件：**
- 创建：`src/main/java/com/buildbot/blueprint/LitematicaAdapter.java`

所有对 Litematica 内部类的引用隔离在此文件，且全程 try/catch，失败降级。

- [ ] **步骤 1：实现适配器**

`src/main/java/com/buildbot/blueprint/LitematicaAdapter.java`：

```java
package com.buildbot.blueprint;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 方案 A：从玩家当前 Litematica 投影读取蓝图。
 * 通过反射调用 Litematica 内部类（DataManager / SchematicPlacementManager）。
 * Litematica 作为可选依赖（recommends），不在场则本类不可用。
 *
 * 所有 Litematica 类引用都包裹在 try/catch ReflectiveOperationException 中，
 * 失败时抛出可识别的 LitematicaUnavailableException 由上层降级到文件模式。
 */
public class LitematicaAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/Litematica");

    public static boolean isAvailable() {
        return FabricLoader.getInstance().isModLoaded("litematica");
    }

    /**
     * 读取当前 Litematica 投影。若无激活投影或读取失败，抛 LitematicaUnavailableException。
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
     * 实际反射调用。隔离在单独方法以便测试 mock。
     * 调用链（基于 masa pre-rewrite 源码，fi.dy.masa.litematica）：
     *   DataManager.getSchematicPlacementManager()
     *     .getAllSchematicPlacements()  -> List<SchematicPlacement>
     *   每个 placement: getOrigin() -> BlockPos; getSchematic() -> Schematic
     *     Schematic.getSubRegionBoxes(...) + BlockState palette 解码
     *
     * 注意：BlockPos 在 masa 是 fi.dy.masa.malilib.util.PositionUtils，
     * 需转成 net.minecraft.util.math.BlockPos。
     *
     * 本方法在执行时按实际 Litematica 26.1 的内部 API 调整方法名。
     * 首次接入时建议断点确认返回类型。
     */
    @SuppressWarnings("unchecked")
    private static List<Blueprint> doRead() throws ReflectiveOperationException {
        List<Blueprint> out = new ArrayList<>();

        Class<?> dataManager = Class.forName("fi.dy.masa.litematica.data.DataManager");
        Object mgr = dataManager.getMethod("getSchematicPlacementManager").invoke(null);
        List<Object> placements = (List<Object>) mgr.getClass()
                .getMethod("getAllSchematicPlacements").invoke(mgr);

        for (Object placement : placements) {
            // 注：enabled 检查视 API 而定
            String name = (String) placement.getClass().getMethod("getName").invoke(placement);
            BlockPos origin = masaOriginToMc(placement.getClass().getMethod("getOrigin").invoke(placement));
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
     * 从 Schematic 提取方块。因 Schematic API 复杂，初版采用简化策略：
     * 调 Schematic.getSubRegionBoxes(ALL) 拿区域，每区域拿 BlockState palette + 坐标迭代。
     * 若 API 不便，初版可降级为：仅返回 origin + 空 placements，由 NBT 文件模式兜底。
     *
     * TODO（执行时按实测 API 完善）：见 spec §4 方案 A 风险。
     */
    private static List<BlockPlacement> extractBlocks(Object placement, BlockPos origin)
            throws ReflectiveOperationException {
        // 初版：返回空列表占位，强制走文件模式补全方块。
        // 待接入实测后填充。返回空不会破坏流水线（只是此蓝图无方块要建）。
        LOGGER.warn("extractBlocks not fully implemented; returning empty. Use file mode for now.");
        return new ArrayList<>();
    }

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
```

> **执行者注意：** `extractBlocks` 在首版返回空是**有意为之的降级**——保证编译和反射框架可用，方块提取的完整实现对 Litematica 26.1 实际 API 的依赖很强，建议在能跑游戏的开发环境里用断点确认 `SchematicPlacement` / `Schematic` 的方法签名后再补全（这是本计划里唯一明确标注"需实测"的占位）。即使初版只有 origin 没有方块，文件模式（任务 4）已能完整支持建造，功能不被阻塞。

- [ ] **步骤 2：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL（Litematica 类通过反射访问，编译期不依赖它们存在）。

- [ ] **步骤 3：Commit**

```bash
git add src/main/java/com/buildbot/blueprint/LitematicaAdapter.java
git commit -m "feat(blueprint): LitematicaAdapter with reflection-based API access (extractBlocks TBD)"
```

---

## 任务 6：SubstitutionRules（等价替代规则，TDD）

**文件：**
- 创建：`src/main/java/com/buildbot/build/SubstitutionRules.java`
- 测试：`src/test/java/com/buildbot/build/SubstitutionRulesTest.java`

- [ ] **步骤 1：编写失败测试**

`src/test/java/com/buildbot/build/SubstitutionRulesTest.java`：

```java
package com.buildbot.build;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SubstitutionRulesTest {

    @Test
    void planksSubstituteAmongThemselves() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        // 用字符串 id 代替 Item 测试纯逻辑
        assertTrue(rules.areEquivalent("minecraft:oak_planks", "minecraft:spruce_planks"));
        assertTrue(rules.areEquivalent("minecraft:birch_planks", "minecraft:jungle_planks"));
    }

    @Test
    void logsSubstituteAmongThemselves() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertTrue(rules.areEquivalent("minecraft:oak_log", "minecraft:dark_oak_log"));
    }

    @Test
    void unrelatedItemsNotEquivalent() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertFalse(rules.areEquivalent("minecraft:stone", "minecraft:oak_planks"));
        assertFalse(rules.areEquivalent("minecraft:dirt", "minecraft:stone"));
    }

    @Test
    void stoneAndCobblestoneEquivalent() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        assertTrue(rules.areEquivalent("minecraft:stone", "minecraft:cobblestone"));
    }

    @Test
    void customRuleMergesWithDefaults() {
        SubstitutionRules rules = SubstitutionRules.defaults();
        rules.addEquivalenceClass("minecraft:wool_white", "minecraft:wool_red", "minecraft:wool_blue");
        assertTrue(rules.areEquivalent("minecraft:wool_white", "minecraft:wool_blue"));
    }
}
```

- [ ] **步骤 2：运行测试验证失败**

运行：`./gradlew test --tests SubstitutionRulesTest`
预期：编译失败（类不存在）。

- [ ] **步骤 3：实现 SubstitutionRules**

用字符串 id 做纯逻辑（运行时再转 Item→id），便于单测。

`src/main/java/com/buildbot/build/SubstitutionRules.java`：

```java
package com.buildbot.build;

import java.util.*;

/**
 * 等价替代规则：哪些方块/物品在建造时可互相替代。
 * 用并查集（Union-Find）维护等价类。
 *
 * 内置默认等价类：木板互通、原木互通、石头/圆石/深板岩互通。
 * 可通过 addEquivalenceClass 扩展，与默认合并。
 */
public class SubstitutionRules {

    private final Map<String, String> parent = new HashMap<>();

    /** 创建空规则集。 */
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

    /** 添加一个等价类（任意数量成员）。 */
    public void addEquivalenceClass(String... ids) {
        if (ids.length == 0) return;
        String root = ids[0];
        for (int i = 1; i < ids.length; i++) {
            union(root, ids[i]);
        }
    }

    public boolean areEquivalent(String a, String b) {
        if (a.equals(b)) return true;
        return find(a) != null && find(a).equals(find(b));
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
```

- [ ] **步骤 4：运行测试验证通过**

运行：`./gradlew test --tests SubstitutionRulesTest`
预期：5 个测试 PASS。

- [ ] **步骤 5：Commit**

```bash
git add src/main/java/com/buildbot/build/SubstitutionRules.java src/test/java/com/buildbot/build/SubstitutionRulesTest.java
git commit -m "feat(build): SubstitutionRules union-find equivalence (TDD)"
```

---

## 任务 7：ChestScanner（扫描 + 排除）

**文件：**
- 创建：`src/main/java/com/buildbot/material/ChestScanner.java`

- [ ] **步骤 1：实现扫描器**

`src/main/java/com/buildbot/material/ChestScanner.java`：

```java
package com.buildbot.material;

import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 扫描玩家周围半径内的可取材容器（箱子/木桶/潜影盒）。
 * 排除清单通过坐标集合过滤。
 */
public class ChestScanner {

    public record ChestInfo(BlockPos pos, List<ItemStack> snapshot) {}

    /** 扫描 center 半径 radius 内所有 Inventory 方块实体，排除 excluded 中的坐标。 */
    public static List<ChestInfo> scan(World world, BlockPos center, int radius, Set<BlockPos> excluded) {
        List<ChestInfo> result = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();   // 处理双层箱子的两个半身
        for (BlockPos pos : iterateBox(center, radius)) {
            if (excluded.contains(pos)) continue;
            if (seen.contains(pos)) continue;
            BlockEntity be = world.getBlockEntity(pos);
            if (be instanceof Inventory inv && !isFullSlotEmpty(inv)) {
                List<ItemStack> snap = snapshot(inv);
                if (!snap.isEmpty()) {
                    result.add(new ChestInfo(pos.toImmutable(), snap));
                    seen.add(pos.toImmutable());
                }
            }
        }
        return result;
    }

    private static List<BlockPos> iterateBox(BlockPos center, int radius) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = -radius; x <= radius; x++)
            for (int y = -radius; y <= radius; y++)
                for (int z = -radius; z <= radius; z++)
                    out.add(center.add(x, y, z));
        return out;
    }

    private static boolean isFullSlotEmpty(Inventory inv) {
        for (int i = 0; i < inv.size(); i++) {
            if (!inv.getStack(i).isEmpty()) return false;
        }
        return true;
    }

    private static List<ItemStack> snapshot(Inventory inv) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (!s.isEmpty()) out.add(s.copy());
        }
        return out;
    }
}
```

- [ ] **步骤 2：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。若 yarn 方法名不同（`getStack` / `size` 在某些 yarn 版本叫别的），查 linkie 调整。

- [ ] **步骤 3：Commit**

```bash
git add src/main/java/com/buildbot/material/ChestScanner.java
git commit -m "feat(material): ChestScanner radius scan with exclusion set"
```

---

## 任务 8：MaterialGatherer（取材引擎）

**文件：**
- 创建：`src/main/java/com/buildbot/material/MaterialGatherer.java`

- [ ] **步骤 1：实现取材引擎**

`src/main/java/com/buildbot/material/MaterialGatherer.java`：

```java
package com.buildbot.material;

import com.buildbot.blueprint.Blueprint;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

/**
 * 取材引擎：统计需求 -> 校验缺口 -> 从箱子取出物品到 MaterialPool。
 * 单人世界无并发，直接修改箱子 inventory。
 */
public class MaterialGatherer {

    /** 取材结果。缺口为空表示可开始建造。 */
    public record GatherResult(MaterialPool pool, Map<Item, Integer> shortfalls) {
        public boolean hasShortfall() { return !shortfalls.isEmpty(); }
    }

    /**
     * 执行取材。chests 为已扫描（已排除）的箱子。
     * @return 取材结果；如有缺口则 pool 仅含部分材料、shortfalls 列出缺口。
     */
    public GatherResult gather(World world, Blueprint blueprint, List<ChestScanner.ChestInfo> chests) {
        Map<Item, Integer> requirements = blueprint.materialRequirements();

        // 1. 统计可用量
        Map<Item, Integer> available = new HashMap<>();
        for (ChestScanner.ChestInfo c : chests) {
            for (ItemStack s : c.snapshot()) {
                available.merge(s.getItem(), s.getCount(), Integer::sum);
            }
        }

        // 2. 校验缺口
        Map<Item, Integer> shortfalls = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> req : requirements.entrySet()) {
            int have = available.getOrDefault(req.getKey(), 0);
            if (have < req.getValue()) {
                shortfalls.put(req.getKey(), req.getValue() - have);
            }
        }
        if (!shortfalls.isEmpty()) {
            return new GatherResult(new MaterialPool(), shortfalls);
        }

        // 3. 取材：从箱子实际取出，放入 pool
        MaterialPool pool = new MaterialPool();
        Map<Item, Integer> stillNeeded = new HashMap<>(requirements);
        for (ChestScanner.ChestInfo c : chests) {
            BlockEntityHandle be = open(world, c.pos());
            if (be == null) continue;
            for (int slot = 0; slot < be.size(); slot++) {
                ItemStack stack = be.getStack(slot);
                if (stack.isEmpty()) continue;
                Item item = stack.getItem();
                Integer need = stillNeeded.get(item);
                if (need == null || need <= 0) continue;
                int take = Math.min(need, stack.getCount());
                be.setStack(slot, stack.copyWithCount(stack.getCount() - take));
                pool.add(item, take);
                int left = need - take;
                if (left <= 0) stillNeeded.remove(item);
                else stillNeeded.put(item, left);
            }
        }
        return new GatherResult(pool, Map.of());
    }

    /** 打开箱子 BlockEntity 的轻量包装，便于测试 mock。 */
    private BlockEntityHandle open(World world, BlockPos pos) {
        var be = world.getBlockEntity(pos);
        if (be instanceof Inventory inv) return new BlockEntityHandle(inv);
        return null;
    }

    public interface BlockEntityHandle {
        int size();
        ItemStack getStack(int slot);
        void setStack(int slot, ItemStack stack);
    }

    private record BlockEntityHandle(Inventory inv) ... 
    // 注：上面的 record 写法不完整，下面给完整内嵌实现类
}
```

> ⚠️ 上面 `BlockEntityHandle` 的 record 内嵌有问题（不能既是 record 又 impl interface 那样写）。完整正确版本：

```java
package com.buildbot.material;

import com.buildbot.blueprint.Blueprint;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.*;

public class MaterialGatherer {

    public record GatherResult(MaterialPool pool, Map<Item, Integer> shortfalls) {
        public boolean hasShortfall() { return !shortfalls.isEmpty(); }
    }

    public GatherResult gather(World world, Blueprint blueprint, List<ChestScanner.ChestInfo> chests) {
        Map<Item, Integer> requirements = blueprint.materialRequirements();

        Map<Item, Integer> available = new HashMap<>();
        for (ChestScanner.ChestInfo c : chests) {
            for (ItemStack s : c.snapshot()) {
                available.merge(s.getItem(), s.getCount(), Integer::sum);
            }
        }

        Map<Item, Integer> shortfalls = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> req : requirements.entrySet()) {
            int have = available.getOrDefault(req.getKey(), 0);
            if (have < req.getValue()) shortfalls.put(req.getKey(), req.getValue() - have);
        }
        if (!shortfalls.isEmpty()) return new GatherResult(new MaterialPool(), shortfalls);

        MaterialPool pool = new MaterialPool();
        Map<Item, Integer> stillNeeded = new HashMap<>(requirements);
        for (ChestScanner.ChestInfo c : chests) {
            Inventory inv = openInventory(world, c.pos());
            if (inv == null) continue;
            for (int slot = 0; slot < inv.size(); slot++) {
                ItemStack stack = inv.getStack(slot);
                if (stack.isEmpty()) continue;
                Item item = stack.getItem();
                Integer need = stillNeeded.get(item);
                if (need == null || need <= 0) continue;
                int take = Math.min(need, stack.getCount());
                inv.getStack(slot).setCount(stack.getCount() - take);
                pool.add(item, take);
                int left = need - take;
                if (left <= 0) stillNeeded.remove(item);
                else stillNeeded.put(item, left);
            }
        }
        return new GatherResult(pool, Map.of());
    }

    private Inventory openInventory(World world, BlockPos pos) {
        var be = world.getBlockEntity(pos);
        return (be instanceof Inventory inv) ? inv : null;
    }
}
```

（任务 8 步骤 1 最终落地用这个完整版本，弃用上面带 `BlockEntityHandle` 的草稿。）

- [ ] **步骤 2：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。

- [ ] **步骤 3：Commit**

```java
// （commit 见步骤 4）
```

- [ ] **步骤 4：Commit**

```bash
git add src/main/java/com/buildbot/material/MaterialGatherer.java
git commit -m "feat(material): MaterialGatherer with shortfall detection"
```

---

## 任务 9：BuildTask + BuildEngine（建造状态机）

**文件：**
- 创建：`src/main/java/com/buildbot/build/BuildTask.java`
- 创建：`src/main/java/com/buildbot/build/BuildEngine.java`

- [ ] **步骤 1：实现 BuildTask 状态**

`src/main/java/com/buildbot/build/BuildTask.java`：

```java
package com.buildbot.build;

import com.buildbot.blueprint.Blueprint;
import com.buildbot.material.MaterialPool;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次建造任务的运行时状态。
 * cursor 推进；status 流转；problems 记录异常。
 */
public class BuildTask {
    public enum Status { IDLE, RUNNING, PAUSED, DONE, FAILED }

    private final Blueprint blueprint;
    private final MaterialPool pool;
    private final SubstitutionRules rules;
    private int cursor = 0;
    private Status status = Status.IDLE;
    private final List<String> problems = new ArrayList<>();

    public BuildTask(Blueprint blueprint, MaterialPool pool, SubstitutionRules rules) {
        this.blueprint = blueprint;
        this.pool = pool;
        this.rules = rules;
    }

    public Blueprint blueprint() { return blueprint; }
    public int cursor() { return cursor; }
    public int total() { return blueprint.placements().size(); }
    public Status status() { return status; }
    public List<String> problems() { return problems; }

    public void start() { status = Status.RUNNING; }
    public void pause() { if (status == Status.RUNNING) status = Status.PAUSED; }
    public void resume() { if (status == Status.PAUSED) status = Status.RUNNING; }
    public void cancel() { status = Status.FAILED; }

    void markDone() { status = Status.DONE; }
    void markFailed(String reason) { status = Status.FAILED; problems.add(reason); }
    void recordProblem(String p) { problems.add(p); }
    void advanceCursor() { cursor++; }

    Blueprint blueprintRef() { return blueprint; }
    MaterialPool poolRef() { return pool; }
    SubstitutionRules rulesRef() { return rules; }
}
```

- [ ] **步骤 2：实现 BuildEngine（tick 状态机）**

`src/main/java/com/buildbot/build/BuildEngine.java`：

```java
package com.buildbot.build;

import com.buildbot.blueprint.BlockPlacement;
import com.buildbot.config.BuildBotConfig;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * 建造引擎：tick 驱动的限速状态机。
 * 每 tick 处理 config.blocksPerTick 个 placement。
 *
 * 单例：同一时刻只有一个活动任务（首版不支持并行）。
 */
public class BuildEngine {
    private static final Logger LOGGER = LoggerFactory.getLogger("BuildBot/Engine");
    public static final BuildEngine INSTANCE = new BuildEngine();

    private BuildTask task = null;

    public boolean isBusy() { return task != null && task.status() == BuildTask.Status.RUNNING; }
    public BuildTask currentTask() { return task; }

    public void start(BuildTask t) {
        if (task != null && task.status() == BuildTask.Status.RUNNING) {
            LOGGER.warn("A build is already running; ignore start.");
            return;
        }
        task = t;
        t.start();
    }

    /** 由 ServerTickEvents.END_SERVER_TICK 每 tick 调用。 */
    public void tick() {
        if (task == null) return;
        if (task.status() != BuildTask.Status.RUNNING) return;

        IntegratedServer server = MinecraftClient.getInstance().getServer();
        if (server == null) return;
        World overworld = server.getOverworld();
        if (overworld == null) return;

        int budget = BuildBotConfig.get().blocksPerTick();
        for (int i = 0; i < budget && task.status() == BuildTask.Status.RUNNING; i++) {
            if (task.cursor() >= task.total()) {
                task.markDone();
                LOGGER.info("Build complete: {}", task.blueprint().name());
                return;
            }
            BlockPlacement p = task.blueprint().placements().get(task.cursor());
            placeOne(overworld, p, task);
            task.advanceCursor();
        }
    }

    private void placeOne(World world, BlockPlacement p, BuildTask task) {
        // 1. 材料匹配（含等价替代）
        Item needed = p.target().getBlock().asItem();
        if (task.poolRef().consume(needed, 1)) {
            // 直接用
        } else {
            Optional<Item> sub = findSubstitute(task, needed);
            if (sub.isEmpty()) {
                task.markFailed("Out of material for " + needed
                        + " at " + p.worldPos() + " (cursor " + task.cursor() + ")");
                return;
            }
            task.poolRef().consume(sub.get(), 1);
        }

        // 2. 清理原位
        BlockState cur = world.getBlockState(p.worldPos());
        boolean clearExisting = BuildBotConfig.get().clearExisting();
        if (!cur.isAir() && !cur.isReplaceable()) {
            if (!clearExisting) {
                // 安全模式：不破坏，跳过
                task.recordProblem("Skipped (would break existing) at " + p.worldPos());
                return;
            }
            world.breakBlock(p.worldPos(), true);   // 掉落物生成
        }
        if (cur.equals(p.target())) {
            return; // 已经对了
        }

        // 3. 放置
        boolean ok = world.setBlockState(p.worldPos(), p.target(), net.minecraft.block.Block.NOTIFY_ALL);
        if (!ok) {
            task.recordProblem("setBlockState failed at " + p.worldPos());
        }
    }

    private Optional<Item> findSubstitute(BuildTask task, Item needed) {
        String neededId = net.minecraft.registry.Registries.ITEM.getId(needed).toString();
        if (!BuildBotConfig.get().allowSubstitution()) return Optional.empty();
        // 遍历 pool 找等价物品
        for (Item candidate : task.poolRef().snapshot().keySet()) {
            String candId = net.minecraft.registry.Registries.ITEM.getId(candidate).toString();
            if (task.rulesRef().areEquivalent(neededId, candId)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }
}
```

- [ ] **步骤 3：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。`BuildBotConfig` 在任务 10 实现，本步骤会因 config 类不存在失败——**先做任务 10 步骤 1-2 创建 BuildBotConfig 骨架，再回来编译**。

> 执行顺序提示：任务 9 与任务 10 有循环依赖。建议先做任务 10 步骤 1-2（BuildBotConfig 骨架），再回头编译任务 9。本计划按职责分组排序，执行者可灵活调整。

- [ ] **步骤 4：Commit**

```bash
git add src/main/java/com/buildbot/build/BuildTask.java src/main/java/com/buildbot/build/BuildEngine.java
git commit -m "feat(build): BuildTask state + tick-driven BuildEngine state machine"
```

---

## 任务 10：BuildBotConfig（持久化配置）

**文件：**
- 创建：`src/main/java/com/buildbot/config/BuildBotConfig.java`

- [ ] **步骤 1：实现配置类（先骨架，满足任务 9 编译）**

```java
package com.buildbot.config;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * BuildBot 运行时配置。持久化到 config/buildbot.json。
 * 单例，游戏启动时加载。
 */
public class BuildBotConfig {
    private static final BuildBotConfig INSTANCE = new BuildBotConfig();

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
}
```

- [ ] **步骤 2：验证编译（连同任务 9）**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。

- [ ] **步骤 3：添加 JSON 持久化（加载 + 保存）**

扩展 `BuildBotConfig`，加 `load()` / `save()`：

```java
// 在 BuildBotConfig 类内追加：

    private static final java.nio.file.Path PATH =
            java.nio.file.Paths.get("config", "buildbot.json");

    public static void load() {
        try {
            if (!java.nio.file.Files.exists(PATH)) return;
            String json = java.nio.file.Files.readString(PATH);
            com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            INSTANCE.scanRadius = o.has("scanRadius") ? o.get("scanRadius").getAsInt() : 32;
            INSTANCE.blocksPerTick = o.has("blocksPerTick") ? o.get("blocksPerTick").getAsInt() : 16;
            INSTANCE.allowSubstitution = !o.has("allowSubstitution") || o.get("allowSubstitution").getAsBoolean();
            INSTANCE.clearExisting = !o.has("clearExisting") || o.get("clearExisting").getAsBoolean();
            INSTANCE.excludedChests.clear();
            if (o.has("excludedChests")) {
                for (var e : o.getAsJsonArray("excludedChests")) {
                    var c = e.getAsJsonObject();
                    INSTANCE.excludedChests.add(new BlockPos(
                            c.get("x").getAsInt(), c.get("y").getAsInt(), c.get("z").getAsInt()));
                }
            }
        } catch (Exception ex) {
            BuildBotConfigInstance_logger().warn("Failed to load buildbot config", ex);
        }
    }

    public static void save() {
        try {
            java.nio.file.Files.createDirectories(PATH.getParent());
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("scanRadius", INSTANCE.scanRadius);
            o.addProperty("blocksPerTick", INSTANCE.blocksPerTick);
            o.addProperty("allowSubstitution", INSTANCE.allowSubstitution);
            o.addProperty("clearExisting", INSTANCE.clearExisting);
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            for (BlockPos p : INSTANCE.excludedChests) {
                com.google.gson.JsonObject c = new com.google.gson.JsonObject();
                c.addProperty("x", p.getX()); c.addProperty("y", p.getY()); c.addProperty("z", p.getZ());
                arr.add(c);
            }
            o.add("excludedChests", arr);
            java.nio.file.Files.writeString(PATH, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(o));
        } catch (Exception ex) {
            BuildBotConfigInstance_logger().warn("Failed to save buildbot config", ex);
        }
    }

    private static org.slf4j.Logger BuildBotConfigInstance_logger() {
        return org.slf4j.LoggerFactory.getLogger("BuildBot/Config");
    }
```

> ⚠️ Gson 在 MC 运行时自带（com.google.gson.*），但 compileOnly 范围可能不够。如果编译报 gson 找不到，在 `build.gradle` 加 `implementation 'com.google.code.gson:gson:2.10.1'`。MC 客户端运行时也有 gson，不冲突。

- [ ] **步骤 4：在 BuildBotMod.onInitialize 调用 load()**

修改 `BuildBotMod.java` 的 `onInitialize`：

```java
@Override
public void onInitialize() {
    LOGGER.info("[BuildBot] Initializing.");
    com.buildbot.config.BuildBotConfig.load();
}
```

- [ ] **步骤 5：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。

- [ ] **步骤 6：Commit**

```bash
git add src/main/java/com/buildbot/config/BuildBotConfig.java src/main/java/com/buildbot/BuildBotMod.java
git commit -m "feat(config): persistent JSON config with load/save"
```

---

## 任务 11：客户端入口 + 按键绑定 + Tick 注册

**文件：**
- 创建：`src/main/java/com/buildbot/client/BuildBotKeyBindings.java`
- 修改：`src/main/java/com/buildbot/client/ClientInit.java`
- 修改：`src/main/java/com/buildbot/BuildBotMod.java`

- [ ] **步骤 1：实现按键绑定**

`src/main/java/com/buildbot/client/BuildBotKeyBindings.java`：

```java
package com.buildbot.client;

import com.buildbot.BuildBotMod;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class BuildBotKeyBindings {
    public static KeyBinding OPEN_PANEL;

    public static void register() {
        OPEN_PANEL = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.buildbot.open",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                "BuildBot"
        ));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (OPEN_PANEL.wasPressed()) {
                client.setScreen(new com.buildbot.ui.BuildBotScreen());
            }
        });
    }
}
```

- [ ] **步骤 2：实现 ClientInit（按键 + 注册 BuildEngine tick）**

`src/main/java/com/buildbot/client/ClientInit.java`：

```java
package com.buildbot.client;

import com.buildbot.build.BuildEngine;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ServerTickEvents;

public class ClientInit implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BuildBotKeyBindings.register();
        // 单人 integrated server 的 tick，驱动建造引擎
        ServerTickEvents.END_SERVER_TICK.register(server -> BuildEngine.INSTANCE.tick());
    }
}
```

> 注：`ServerTickEvents.END_SERVER_TICK` 在单人 integrated server 上也会触发（同 JVM）。若该事件不触发 integrated server，改用 `ClientTickEvents.END_CLIENT_TICK` 内手动调 `BuildEngine.INSTANCE.tick()` 并从 `MinecraftClient.getInstance().getServer()` 取 world。

- [ ] **步骤 3：验证编译**

运行：`./gradlew compileJava`
预期：因 `BuildBotScreen` 不存在而失败——这是预期的，进入任务 12 后通过。

- [ ] **步骤 4：Commit（与任务 12 一起）**

---

## 任务 12：BuildBotScreen（主 GUI）

**文件：**
- 创建：`src/main/java/com/buildbot/ui/BuildBotScreen.java`
- 创建：`src/main/java/com/buildbot/ui/ChestPickerScreen.java`

- [ ] **步骤 1：实现 BuildBotScreen**

`src/main/java/com/buildbot/ui/BuildBotScreen.java`：

```java
package com.buildbot.ui;

import com.buildbot.build.BuildEngine;
import com.buildbot.build.BuildTask;
import com.buildbot.build.SubstitutionRules;
import com.buildbot.blueprint.Blueprint;
import com.buildbot.blueprint.LitematicaAdapter;
import com.buildbot.config.BuildBotConfig;
import com.buildbot.material.ChestScanner;
import com.buildbot.material.MaterialGatherer;
import com.buildbot.material.MaterialPool;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

public class BuildBotScreen extends Screen {
    private Blueprint blueprint = null;
    private List<ChestScanner.ChestInfo> scannedChests = new ArrayList<>();
    private String message = "";

    public BuildBotScreen() {
        super(Text.translatable("gui.buildbot.title"));
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = 40;

        // 蓝图来源：当前投影
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.source.projection"),
                b -> loadFromProjection())
                .dimensions(cx - 130, y, 120, 20).build());
        // 蓝图来源：文件（初版仅占位，提示在聊天）
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.source.file"),
                b -> message = "File picker TBD: place .litematica in config/ and use /buildbot load <name>")
                .dimensions(cx + 10, y, 120, 20).build());
        y += 28;

        // 扫描箱子
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.scan"),
                b -> scanChests())
                .dimensions(cx - 130, y, 260, 20).build());
        y += 28;

        // 开始建造
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.start"),
                b -> startBuild())
                .dimensions(cx - 130, y, 120, 20).build());
        // 暂停
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.pause"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().pause(); })
                .dimensions(cx + 10, y, 120, 20).build());
        y += 24;
        // 恢复
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.resume"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().resume(); })
                .dimensions(cx - 130, y, 120, 20).build());
        // 取消
        addDrawableChild(ButtonWidget.builder(
                Text.translatable("gui.buildbot.cancel"),
                b -> { if (BuildEngine.INSTANCE.currentTask() != null) BuildEngine.INSTANCE.currentTask().cancel(); })
                .dimensions(cx + 10, y, 120, 20).build());
    }

    private void loadFromProjection() {
        try {
            List<Blueprint> bps = LitematicaAdapter.readActivePlacements();
            if (bps.isEmpty()) {
                message = "No active Litematica projection.";
            } else {
                blueprint = bps.get(0);   // 初版用第一个
                message = "Loaded: " + blueprint.name() + " (" + blueprint.placements().size() + " blocks)";
            }
        } catch (LitematicaAdapter.LitematicaUnavailableException e) {
            message = "Litematica unavailable: " + e.getMessage() + ". Use file mode.";
        }
    }

    private void scanChests() {
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        BlockPos center = mc.player.getBlockPos();
        scannedChests = ChestScanner.scan(mc.world, center,
                BuildBotConfig.get().scanRadius(), BuildBotConfig.get().excludedChests());
        message = "Scanned " + scannedChests.size() + " chests.";
    }

    private void startBuild() {
        if (blueprint == null) { message = "Load a blueprint first."; return; }
        if (scannedChests.isEmpty()) { message = "Scan chests first."; return; }
        var mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc.world == null) return;

        MaterialGatherer gatherer = new MaterialGatherer();
        MaterialGatherer.GatherResult result = gatherer.gather(mc.world, blueprint, scannedChests);
        if (result.hasShortfall()) {
            message = "Shortfall: " + result.shortfalls();
            return;
        }
        BuildTask task = new BuildTask(blueprint, result.pool(), SubstitutionRules.defaults());
        BuildEngine.INSTANCE.start(task);
        message = "Build started.";
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 15, 0xFFFFFF);
        int y = 160;
        if (blueprint != null) {
            ctx.drawText(this.textRenderer, "Blueprint: " + blueprint.name()
                    + " @ " + blueprint.origin(), 20, y, 0xAAFFAA, false);
            y += 12;
        }
        if (!scannedChests.isEmpty()) {
            ctx.drawText(this.textRenderer, "Chests: " + scannedChests.size(), 20, y, 0xAAAAFF, false);
            y += 12;
        }
        BuildTask t = BuildEngine.INSTANCE.currentTask();
        if (t != null) {
            ctx.drawText(this.textRenderer, "Status: " + t.status()
                    + " " + t.cursor() + "/" + t.total(), 20, y, 0xFFFFAA, false);
            y += 12;
        }
        if (!message.isEmpty()) {
            ctx.drawText(this.textRenderer, message, 20, y, 0xFFAAAA, false);
        }
    }
}
```

- [ ] **步骤 2：创建 ChestPickerScreen 占位**

`src/main/java/com/buildbot/ui/ChestPickerScreen.java`：

```java
package com.buildbot.ui;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/**
 * 箱子勾选/排除子屏。初版占位，后续任务完善列表渲染与排除持久化。
 */
public class ChestPickerScreen extends Screen {
    protected ChestPickerScreen() { super(Text.literal("Chest Picker")); }
    // 完整实现见 spec §7 ChestPickerScreen；初版不阻塞主流程。
}
```

- [ ] **步骤 3：验证编译（全项目）**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。

- [ ] **步骤 4：Commit**

```bash
git add src/main/java/com/buildbot/client/ src/main/java/com/buildbot/ui/
git commit -m "feat(ui): BuildBotScreen main panel + keybinding + tick registration"
```

---

## 任务 13：命令后备（可选但简单）

**文件：**
- 创建：`src/main/java/com/buildbot/command/BuildBotCommands.java`
- 修改：`src/main/java/com/buildbot/BuildBotMod.java`

- [ ] **步骤 1：实现命令**

`src/main/java/com/buildbot/command/BuildBotCommands.java`：

```java
package com.buildbot.command;

import com.buildbot.build.BuildEngine;
import com.buildbot.blueprint.NbtBlueprintParser;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import static net.minecraft.server.command.CommandManager.literal;

public class BuildBotCommands {

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> {
            dispatcher.register(literal("buildbot")
                    .then(literal("pause").executes(c -> {
                        if (BuildEngine.INSTANCE.currentTask() != null) {
                            BuildEngine.INSTANCE.currentTask().pause();
                            c.getSource().sendFeedback(() -> Text.literal("Paused"), false);
                        }
                        return 1;
                    }))
                    .then(literal("resume").executes(c -> {
                        if (BuildEngine.INSTANCE.currentTask() != null) {
                            BuildEngine.INSTANCE.currentTask().resume();
                            c.getSource().sendFeedback(() -> Text.literal("Resumed"), false);
                        }
                        return 1;
                    }))
                    .then(literal("cancel").executes(c -> {
                        if (BuildEngine.INSTANCE.currentTask() != null) {
                            BuildEngine.INSTANCE.currentTask().cancel();
                            c.getSource().sendFeedback(() -> Text.literal("Cancelled"), false);
                        }
                        return 1;
                    })));
        });
    }
}
```

- [ ] **步骤 2：在 BuildBotMod 注册**

修改 `BuildBotMod.onInitialize`：

```java
@Override
public void onInitialize() {
    LOGGER.info("[BuildBot] Initializing.");
    com.buildbot.config.BuildBotConfig.load();
    com.buildbot.command.BuildBotCommands.register();
}
```

- [ ] **步骤 3：验证编译**

运行：`./gradlew compileJava`
预期：BUILD SUCCESSFUL。

- [ ] **步骤 4：Commit**

```bash
git add src/main/java/com/buildbot/command/ src/main/java/com/buildbot/BuildBotMod.java
git commit -m "feat(command): /buildbot pause/resume/cancel commands"
```

---

## 任务 14：游戏内集成验证

- [ ] **步骤 1：构建 jar**

运行：
```bash
cd "C:/Users/xw130/Desktop/mcmod/BuildBot"
./gradlew build
```
预期：BUILD SUCCESSFUL，`build/libs/buildbot-0.1.0.jar` 生成。

- [ ] **步骤 2：准备测试环境**

- 安装 Fabric Loader 26.1 + Fabric API + Litematica（26.1 兼容版）到 Minecraft 26.1 客户端。
- 将 `buildbot-0.1.0.jar` 放入 `.minecraft/mods`。

- [ ] **步骤 3：单人世界冒烟测试**

- 创建单人世界。
- 在地面放一箱石头（64 个）。
- 用 Litematica 加载一个小投影（如 3×1×3 石头平台），放置在箱子旁。
- 按 B 打开 BuildBot 面板。
- 点"Use Current Projection" → 应显示 Loaded: <name> (N blocks)。
  - 若显示 "Litematica unavailable"，说明反射路径或 isModLoaded 失败，记录到 issues，改走文件模式。
  - 若显示 Loaded 但 blocks=0：说明 `extractBlocks` 占位生效（任务 5 标注），此时用文件模式验证 NBT 解析器。
- 点"Scan Chests" → 显示 Scanned 1 chests。
- 点"Start Build" → 应看到 Status: RUNNING，建筑逐格出现。
- 验证：建筑完成、箱子石头被消耗、Status 变 DONE。

- [ ] **步骤 4：文件模式验证（绕过 Litematica 反射）**

- 把一个 `.litematica` 文件放到 `config/buildbot/` 下（命名如 `test.litematica`）。
- 用命令 `/buildbot load test`（本任务需补一个 load 子命令，或临时在 BuildBotScreen 加文件名输入框）。
  - 临时方案：在 `BuildBotScreen` 加一个文本框，输入文件名 + origin 坐标，调用 `NbtBlueprintParser.parse(...)`。
- 验证 NBT 解析器端到端正确：方块类型、位置、数量。

- [ ] **步骤 5：缺口测试**

- 箱子里只放 4 个石头，投影需要 9 个。
- Start Build → 应显示 Shortfall: {minecraft:stone=5}，不开始建造。

- [ ] **步骤 6：清理原位测试**

- 在目标建造区域预放几个泥土方块。
- Start Build → 泥土被拆除（掉落），石头放下。

- [ ] **步骤 7：等价替代测试**

- 投影要橡木木板，箱子里放云杉木板。
- Start Build → 云杉木板成功替代橡木木板被放置。

- [ ] **步骤 8：Commit 验证记录**

```bash
git add docs/specs/2026-07-04-buildbot-plan.md
git commit -m "test: record integration verification results"
```
在计划文档对应复选框打勾并记录任何偏差。

---

## 任务 15：完善 Litematica extractBlocks（补全占位）

**文件：**
- 修改：`src/main/java/com/buildbot/blueprint/LitematicaAdapter.java`（`extractBlocks` 方法）

这是任务 5 明确标注的占位，在游戏内能跑起来后用断点补全。

- [ ] **步骤 1：在开发环境断点确认 Schematic API**

- 在 `LitematicaAdapter.doRead()` 内对第一个 placement 打断点。
- 调用 placement.getClass().getMethods() 记录 `getSchematic` 返回类型。
- 对 Schematic 对象查 `getSubRegionBoxes` / `getBlockStateContainer` 等方法签名。

- [ ] **步骤 2：实现 extractBlocks 完整版**

按实测 API 提取每个 sub-region 的 palette + BlockStates long[]，复用 `BitArray.get` 解包，相对坐标 + region position + origin → 绝对 BlockPos。

- [ ] **步骤 3：验证**

重复任务 14 步骤 3，确认从投影模式读到正确的方块数。

- [ ] **步骤 4：Commit**

```bash
git add src/main/java/com/buildbot/blueprint/LitematicaAdapter.java
git commit -m "feat(blueprint): complete Litematica extractBlocks with real API"
```

---

## 自检

**1. 规格覆盖度：** 逐条对照 spec：
- §1 目标：GUI 触发 ✓（任务 11/12）、读投影 ✓（任务 5/15）、读文件 ✓（任务 4）、扫描+排除箱子 ✓（任务 7）、取材 ✓（任务 8）、等价替代 ✓（任务 6）、清理原位 ✓（任务 9）、限速 ✓（任务 9）。单人为主 ✓。
- §3 架构：三层 + Blueprint 接口 ✓、虚拟材料池 ✓。
- §4 方案 C 混合：A ✓（任务 5/15）、B ✓（任务 4）。
- §5 取材：扫描 ✓、缺口校验 ✓。
- §6 建造：排序 ✓（任务 9 排序代码见下方补充）、替代 ✓、清理 ✓、限速 ✓。
- §7 GUI：BuildBotScreen ✓、ChestPickerScreen 占位。
- §8 错误处理：各阶段失败处理 ✓。
- §9 配置：BuildBotConfig ✓（任务 10）。
- §10 测试：BitArray/MaterialPool/SubstitutionRules 单测 ✓。

**遗漏修复 — placements 排序：** spec §6 要求"按 (y升序, x, z) 排序"。BuildTask 在创建时应排序。补丁：

在 `BuildTask` 构造器内（任务 9 步骤 1），构造前对 placements 排序。修改 `BuildTask` 构造：

```java
public BuildTask(Blueprint blueprint, MaterialPool pool, SubstitutionRules rules) {
    // 排序：从下到上（y 升序），再 x，再 z，避免悬浮掉落
    this.sortedPlacements = blueprint.placements().stream()
            .sorted(java.util.Comparator
                    .comparingInt((BlockPlacement p) -> p.worldPos().getY())
                    .thenComparingInt(p -> p.worldPos().getX())
                    .thenComparingInt(p -> p.worldPos().getZ()))
            .toList();
    this.blueprint = new SortedBlueprint(blueprint, sortedPlacements);
    this.pool = pool;
    this.rules = rules;
}
```

并加一个内部 SortedBlueprint 包装（实现 Blueprint 接口，placements() 返回已排序列表）。**执行者在实现任务 9 时采用这个版本。**

**2. 占位符扫描：** 任务 5 `extractBlocks` 和任务 15 是明确分阶段的（先骨架后补全），已注明原因和触发条件，不算缺陷。其余步骤均有完整代码。

**3. 类型一致性：** `Blueprint` 接口（任务 2）的 `name()/origin()/placements()/materialRequirements()` 在任务 4/5/9/12 使用一致。`MaterialPool.consume(Item,int)/add(Item,int)/available(Item)/snapshot()` 在任务 3/8/9 使用一致。`BuildTask.status()/cursor()/poolRef()/rulesRef()` 在任务 9 内部和任务 12 GUI 使用一致。`SubstitutionRules.areEquivalent(String,String)` 在任务 6（测试）和任务 9（引擎，经 id 转换）使用一致。

---

## 执行交接

计划已完成并保存到 `BuildBot/docs/specs/2026-07-04-buildbot-plan.md`。两种执行方式：

**1. 子代理驱动（推荐）** - 每个任务调度一个新子代理，任务间审查，快速迭代。

**2. 内联执行** - 在当前会话用 executing-plans 执行，批量执行设检查点。

选哪种方式？
