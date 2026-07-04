# BuildBot

一个 Minecraft **Fabric** 客户端 mod：读取你的 **Litematica** 投影，自动从附近箱子里取出材料，按投影逐格建造。

> "召唤 bot 帮我根据投影自动拿箱子的材料去做建筑" —— 适合生电玩家按蓝图批量搭建。

## 功能

- 📐 **读 Litematica 投影**：直接读取当前激活的投影（方块布局 + 放置位置），无需手动导出文件
- 📦 **自动取材**：扫描玩家周围半径内的箱子，从你**真实的库存**里取出蓝图需要的材料
- 🚫 **不作弊**：材料不够会停下并报告缺口（缺什么、缺多少），绝不凭空产生方块
- 🔨 **自动建造**：按投影逐格放置，从下往上、限速执行（默认 16 格/tick，避免卡服）
- 🔄 **等价替代**：木板互通、原木互通、石头/圆石/深板岩互通（可配置）
- 🧱 **清理原位**：建造位置已有方块时先拆除（掉落物正常生成），再放置
- 🇨🇳 **中文 GUI**：按 B 键打开面板，全程中文
- ⌨️ **命令后备**：`/buildbot scan|load|autotest|selftest|pause|resume|cancel|status`

## 工作流程

1. 用 **Litematica**（按 M）加载并放置一个投影
2. 在身边放一个**装满材料的箱子**
3. 按 **B** 打开 BuildBot 面板
4. 依次点：**加载蓝图 → 扫描箱子 → 开始建造**
5. bot 从你的箱子取材，按投影逐格建造

材料不足时自动停下，告诉你缺什么。

## 环境要求

| 项 | 版本 |
|---|---|
| Minecraft | 26.1.2 |
| 加载器 | Fabric Loader 0.18.4+ |
| Java | 25 |
| Fabric API | 26.1.x |
| Litematica（可选，但推荐） | 0.27.x（26.1 兼容版） |
| malilib（Litematica 依赖） | 0.28.x |

**单人世界为主**（客户端 mod，bot 逻辑跑在 integrated server 同 JVM）。多人专用服需额外做客户端→服务端网络包同步，目前未实现。

## 安装

1. 从 [Releases](../../releases) 下载 `buildbot-<version>.jar`
2. 放入 `.minecraft/mods/`
3. 同时安装 Fabric API、Litematica、malilib（版本见上表）
4. 用 Fabric 26.1.2 启动游戏

## 从源码构建

```bash
git clone https://github.com/ASPshijiu/BuildBot.git
cd BuildBot
```

**需要 Java 25**（本机 JDK 路径在 `gradle.properties` 的 `org.gradle.java.installations.paths` 配置）。

### 获取 Litematica 编译依赖

本项目 `compileOnly` 引用了 Litematica 和 malilib 的 jar（用于编译期访问其类，**不打包进产物**）。由于版权和体积，这两个 jar 不纳入 git。构建前请：

1. 从 [Modrinth - Litematica](https://modrinth.com/mod/litematica/versions) 下载 26.1 兼容版（如 `litematica-fabric-26.1.2-0.27.8.jar`）
2. 从 [Modrinth - MaLiLib](https://modrinth.com/mod/malilib/versions) 下载对应版（如 `malilib-fabric-26.1.2-0.28.8.jar`）
3. 放入项目根目录的 `libs/` 文件夹

```bash
mkdir -p libs
# 把下载的两个 jar 放进 libs/
./gradlew build
# 产物在 build/libs/buildbot-<version>.jar
```

运行时（`runClient` 测试）还需要把这两个 jar 复制到 `run/mods/`，或直接用你的游戏 `.minecraft/mods/`。

## 架构

```
GUI 触发 → 三段流水线：
  ① 蓝图数据层 (Blueprint)
     ├─ LitematicaAdapter   读当前投影（WorldSchematic 方案）
     └─ NbtBlueprintParser  解析 .litematica 文件（兜底）
  ② 取材引擎 (MaterialGatherer)
     └─ 扫描箱子 + 缺口校验 + 取出到虚拟材料池
  ③ 建造引擎 (BuildEngine)
     └─ tick 限速状态机，等价替代 + 清理原位 + 放置
```

**读投影用的是 [aleksilassila/litematica-printer](https://github.com/aleksilassila/litematica-printer) 的方案 A**：Litematica 已经把激活投影实时"打印"进一个虚拟世界 `WorldSchematic`，所有 sub-region 偏移/镜像/旋转/palette 解码它都算好了。BuildBot 只需遍历 placement 包围盒、对每格 `WorldSchematic.getBlockState()` 取目标方块即可——无需自己处理复杂的 schematic 内部结构。

## 配置

`config/buildbot.json`：

```json
{
  "scanRadius": 32,
  "blocksPerTick": 16,
  "allowSubstitution": true,
  "clearExisting": true,
  "excludedChests": []
}
```

## 命令

| 命令 | 作用 |
|---|---|
| `/buildbot scan` | 从玩家位置扫描箱子，报告数量和坐标（诊断用） |
| `/buildbot load <文件名> <x y z>` | 加载 `config/buildbot/<文件名>.litematica` 到指定原点 |
| `/buildbot autotest` | 一键全自动（自动放箱子+塞石头+加载测试蓝图+建造，**创造/测试用**） |
| `/buildbot selftest` | 解析 `config/buildbot/test.litematica`，报告方块数（验证解析器） |
| `/buildbot status` | 查看当前建造进度 |
| `/buildbot pause` / `resume` / `cancel` | 控制建造 |

## 已知限制

- **超大投影**：`WorldSchematic` 只加载玩家附近已加载的 chunk，远处方块读不到。需要玩家在现场分段建造。
- **多人服**：未实现客户端→服务端网络包，目前仅单人世界。
- **等价替代**：内置常见等价类，复杂替代规则需在 `SubstitutionRules` 扩展。

## License

MIT

## 致谢

- 投影读取方案参考 [aleksilassila/litematica-printer](https://github.com/aleksilassila/litematica-printer)
- 依赖 [Litematica](https://github.com/maruohon/litematica)（by masa）和 [malilib](https://github.com/maruohon/malilib)
