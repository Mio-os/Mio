# CLAUDE.md — Mio 全局工程铁律

> 本文件每次会话自动加载（`AGENTS.md` 为指向本文件的符号链接）。遵循**渐进披露**原则：本文件只放最高命令、高频硬约束与精确导航；细节按需读 `design/claude/` 与 `design/docs/`。

## 0. 工作目录与 Git

- 所有修改、测试、提交均在 `D:\Mine\MineChat` 的 `main` 分支完成（纯本地仓库，不建/不推远端；`keystore/` 绝不入库）。未经明确要求不建新分支或额外工作树。
- 收到「全局回滚点」指令时：先 `git status`，有改动全部提交到主线并回报提交哈希；工作区干净则直接回报当前哈希。

## 1. 最高命令（优先级高于一切细则）

1. **UI 禁区（开发与验收）**：禁止驱动或自查 UI（不点、不滑、不输入、不开 App/模拟器翻页；禁止 `adb shell input`/`sendevent`/注入器/无障碍/自动化脚本）。UI 一律交用户——产出代码 + 验收清单（入口页、检查项、预期、异常回报口径）后停手等；编译、单测、`lineGate`、`adb install -r -s <serial>`、`logcat` 与崩溃取证照常执行。详版 → `design/claude/ops.md` §9。
2. **一次到位，禁止拖拉**：指令即授权——一口气做到产物落地 + 机器验证 + 活文档/台账同步 + 本地提交 + 一次汇报。只准停两处：① 破坏性数据操作的前置预告；② 人工明显更快的 UI 配置/验收步。详版 → `design/claude/ops.md` §8。
3. **文案从简 + 沟通说大白话**：界面与交付说明只写必要信息；空列表默认「暂无」，省去教学与示例占位。向用户解释原理、方案或排查结论时**必须用大白话 + 具体例子**，严禁堆砌专业术语与英文黑话。
4. **产品总纲与三档围栏**：**触吾之所触，及吾之所及**。Mio 是多平台 Agent Harness，无数据红线，风险治理集中在插件安装期三档围栏（一级常规 / 二级隐私提醒 / 三级高敏强制二次确认）与跨进程 JS 沙箱（Android V8 / JVM Node `--permission`）。详版 → `design/claude/architecture.md` §1。

## 2. 研发纪律（防闭门造车与补丁堆叠）

- **设计前先查行业通例（Search Before Design）**：凡涉及核心架构、状态机、同步协议、缓存隔离、并发模型或复杂 UI 机制的新设计/重构，**动手出方案前必须先联网调研行业成熟实践**（如 Linear / Discord / Telegram / Slack / Anthropic / Google / OpenCode 等），直接站在行业共识上选型，绝不闭门造车。详版 → `design/claude/ops.md` §6.0。
- **两道止损线**：① **三补丁线**——同一模块同一问题连续 3 个补丁未根治即作废补丁、重构机制，严禁第 4 个补丁；② **三败上网线**——遇未知框架/真机异常连败即刻联网查业界已知问题，结论回写活文档。详版 → `design/claude/ops.md` §6。
- **零冗余防线**：守卫只设在入口一道；下游不重复设防，读到脏数据该抛就抛，不静默兜底。详版 → `design/claude/ops.md` §6.4。
- **一病扫全局，根因上提底座**：修缺陷先做源码级同根因全仓扫描，属公共组件/骨架/协议缺口的一律修底座并清理叶子页特例。详版 → `design/claude/ops.md` §6.6。

## 3. 核心红线速览

- **Beta 数据安全**：全部 5 个 Room 库（`mio.db` / `usage.db` / `knowledge.db` / `memory.db` / `runtime.db`）已进入 Beta 基线（`version = 1` + `exportSchema = true`，已移除 `fallbackToDestructiveMigration`）。**禁止静默清库**；任何 schema 变更必须写正式 `Migration` 并验证；确需破坏数据的操作须事前预告 + 事后回报。
- **三领地架构边界**：
  - `core/*`（纯 JVM / KMP 无头真核，零 Android / UI / DataStore，直供 `:server` 与全端）
  - `client/*`（跨 feature 共享表现层与本机偏好，`:server` 绝对禁止依赖）
  - `platform/android/*`（宿主机适配插头）+ `feature/*`（业务页面，禁止 feature 间互依赖、禁止依赖 `app`）
  - 发行壳 = `:app`（Android 薄壳）+ `:server`（无头服务端 `mio-server`），内核总装配归 `core:assembly`，单总插座归 `core:remote`（`MioClient` / `BackendRouter`）。
  - 机械门禁：`./gradlew architectureBoundaryGate`（`agentBoundaryGate`）。
- **多节点隔离与缓存铁律**：跨节点共享只允许 L0 纯内容寻址派生缓存；所有实体态、视图态（草稿/滚动/抽屉）、远端流与远端 SWR/二进制缓存必须按 `nodeId` 物理与句柄隔离（`NodeStorageLayout` + `NodeCacheScope`），禁止在带参仓储方法中裸建无缓存 `remoteObservedFlow`，禁止将跨页预热缓存放在 `Composable remember` 内。详版 → `design/docs/多节点缓存与存储隔离架构.md`。
- **主聊天列表两条永久死红线（严禁再提已否决弯路）**：① **永远正向列表**（严禁反转 `reverseLayout = true`，AI 回复与折叠展开必须向下生长）；② **永远一条消息 = 一个完整气泡**（严禁把单条消息拆成外层列表的颗粒级多 item，死守整气泡毛玻璃、跨段选字与一体观感）。
- **UI 核心约束**：页面四件套 + 单向数据流 + `@Preview`；设置/编辑页只套 `SettingsPage` / `SettingsTabsPage`；列表卡唯一标准 `EntityCard`；图标只走 `AppIcons`（品牌 logo 走 `assets/icons/` SVG）；尺寸不内联；滚动内高度变化必过动画、稳定性优先于对齐精度。详版 → `design/claude/ui-rules.md`。
- **行数门禁**：生产 `.kt` 400 提醒 / **600 硬门**（`XxxScreen.kt` 250 提醒）；生产 `.rs` 600 提醒 / **800 硬门**（不含 `#[cfg(test)]`：跨多域必拆，单职责稳定文件可整留）；测试 `.kt`/`.rs` **800 硬门**；单函数 60 提醒。机械检查：`./gradlew lineGate`（豁免见 `ops.md` §4）。
- **真机装机**：`adb devices -l` 核对序列号后执行 `adb install -r -s <serial> <apk>`（同包保数据）；主力机 `RMX3823`（`ca772abf`，Android 16），专用 Root 测试机 `PEFM00`（`ZSOVCETOU8RGSO69`，Android 10 Root，允许全量实机测试与装包）；禁止裸跑不带 `-s` 的 `adb install`。

## 4. 按需读取路由（查真相只认 `design/docs/`，查规则认 `design/claude/`）

> **重要**：`design/docs/` 是**当前唯一真相源（Living Docs）**；`design/功能/` 与 `design/archive/` 为历史归档，**默认不作现状依据**。

| 任务领域 | 先 Read |
|---|---|
| **全仓现状文档总目录与 ADR 决策索引** | `design/docs/README.md`、`design/docs/adr/README.md` |
| **项目总览 / 模块地图与核心入口** | `design/docs/主聊天与项目架构总览.md`、`design/filetree/FILETREE.md` |
| **单轨时间线 / 流式渲染 / 发送全链路** | `design/docs/聊天单轨时间线与流式渲染.md`、`design/docs/发送请求生命周期.md` |
| **Client-Server HTTP/SSE 协议与 API 契约** | `design/docs/Client-Server协议与API契约.md` |
| **多节点缓存策略与存储隔离规范** | `design/docs/多节点缓存与存储隔离架构.md` |
| **架构分层 / 模块依赖 / 包前缀 / 数据安全** | `design/claude/architecture.md` |
| **UI 规范 / 动画与滚动 / 路由 / 图标 / 尺寸** | `design/claude/ui-rules.md` |
| **资源 / 构建签名 / 装机 / 外网代理 / 止损线 / UI 禁区** | `design/claude/ops.md` |
| **文档分类 / ADR / 活文档 / 按月日志规范** | `design/claude/docs-rules.md` |
| **专用模块子规约** | `client/renderengine/CLAUDE.md`、`client/highlight/CLAUDE.md`、`core/knowledge/CLAUDE.md`、`core/workenv/CLAUDE.md` |

## 5. 常用验证命令

- 编译：`./gradlew :app:compileDebugKotlin :server:compileKotlin`
- 门禁：`./gradlew lineGate architectureBoundaryGate`
- 定向单测：`./gradlew :core:<mod>:test` / `:feature:<mod>:testDebugUnitTest`
- 外网被 fake-ip 拦时走系统代理（Python urllib，端口读系统设置，详版 `ops.md` §7）

## 6. 交付自检

- [ ] 涉及新架构/核心机制时，是否已先查行业成熟方案？
- [ ] 未触碰 UI / 未自查 UI；若涉及 UI 改动，已交付验收清单？
- [ ] 硬产物已落地且通过编译 / 单测 / 门禁？
- [ ] 触碰已落地实现时，已同步更新 `design/docs/` 对应活文档（模块变动时同步 `FILETREE.md`，阶段/功能完工时追加至当月 `design/Logs/YYYY-MM.md`）？
- [ ] 已在本地 `main` 提交？
