# CLAUDE.md — Mio 全局工程铁律

> 本文件每次会话自动加载（`AGENTS.md` 为指向本文件的符号链接）。遵循**渐进披露**：只留全局底线、验证命令与按需路由；各端细则就近放子目录 `AGENTS.md` 或 `design/claude/`。

## 0. 仓库与提交

- 全仓在 `D:\Mine\MineChat` 的 `main` 分支本地开发（纯本地仓，不建/不推远端；`keystore/` 绝不入库）。未经明确要求不建新分支或额外工作树。
- 收到「全局回滚点」指令时：先查 `git status`，有改动全部提交到 `main` 并回报哈希；工作区干净直接回报当前哈希。

## 1. 最高指令

1. **数据安全底线**：Beta 五库（`mio.db` / `usage.db` / `knowledge.db` / `memory.db` / `runtime.db`）已移除破坏性回退，**禁止静默清库**；任何 schema 变更必须写正式 `Migration` 并单测验证；破坏性操作必须事前预告。
2. **UI 默认由用户检验**：改完 UI 只交付代码、机器验证与简明验收清单，默认不自行操作或检查界面；**仅在用户明确要求时**才接管真机或桌面端 UI 检查与实测。
3. **一次到位 + 说大白话**：指令即授权——一口气做到产物落地 + 机器验证 + 活文档同步 + 本地提交一次汇报（仅在破坏性操作或需用户拍板处停手）。向用户解释方案与结论必须用**大白话 + 具体例子**；界面与交付文案从简，空列表默认「暂无」。
4. **工程止损与根因治理**：涉及核心架构/协议/并发/复杂交互的新设计前**先上网查行业成熟实践**；同一问题连打 3 个补丁未根治即作废重设计；守卫只设在入口一道（下游不重复兜底，读到脏数据直接报错）；属底座缺口直接修底座并扫全仓同类。

## 2. 全平台架构版图

Mio 是全平台 Agent Harness（产品边界：**触吾之所触，及吾之所及**），采用**双核同协议 + 平台插头 + 多端外壳**：

| 领地 | 路径 | 职责 |
|---|---|---|
| **JVM 先锋无头核** | `core/*` | 纯 JVM/KMP，零 Android/UI/DataStore，快速迭代并直供 Android 嵌入式与 `:server` |
| **Rust 正式无头核** | `core-rs/crates/*` | 全异步低占用真核，与 JVM 核 `/api/v1/*` 协议及 5 库 SQLite 字节级互通 |
| **平台私有插头** | `platform/<os>/*`、`core-rs/platforms/<os>/` | 宿主机专属能力（无障碍、浏览器、沙箱、密钥链、虚拟屏等），启动时注入内核 |
| **Android 端** | `:app`、`client/*`、`feature/*` | Jetpack Compose 客户端壳（`feature/*` 禁互依赖、禁依赖 `:app`） |
| **桌面端** | `desktop/` | Win/macOS/Linux 共用壳（Tauri 2 + TS + React），优先 Sidecar 托管 `mio-server-rs` |
| **无头服务端** | `:server`、`mio-server-rs` | 独立 CLI 服务端发行壳 |

> 模块清单唯一真相源：`settings.gradle.kts`、`core-rs/Cargo.toml`。

## 3. 验证命令（改完必跑）

| 端 / 内核 | 编译与测试 | 门禁 |
|---|---|---|
| **Android / JVM** | `./gradlew :app:compileDebugKotlin :server:compileKotlin`<br>`./gradlew :core:<mod>:test` / `:feature:<mod>:testDebugUnitTest` | `./gradlew lineGate architectureBoundaryGate` |
| **Rust 核** | `cd core-rs; cargo check --workspace`<br>`cd core-rs; cargo test --workspace` | 生产 `.rs` ≤ 800 行（不含测试块） |
| **桌面端** | `cd desktop; pnpm test`<br>`cd desktop; pnpm build` | `cd desktop; pnpm check`（`typecheck` + 11 条架构门禁 + `vitest`） |

## 4. 全平台硬红线

- **公共核零平台分支**：`core/*` 与 `core-rs/crates/*` 禁止写 `if (isAndroid)` / OS 特例业务；全部下沉至平台插头。
- **能力双表分离**：业务页签与工具显隐只听后端 `nodeCapabilities`（`/api/v1/info`），窗口/托盘/桌宠/通知等只听本机 `shellCapabilities`，绝不混用。
- **多节点隔离**：仅 L0 纯内容寻址派生缓存可跨节点共享；实体态、视图态、远端流与 SWR 缓存必须按 `nodeId` 隔离（`NodeStorageLayout` + `NodeCacheScope`），禁止裸建无缓存远端流。
- **主聊天列表死线**：① 永远正向列表（禁 `reverseLayout`）；② 永远一条消息 = 一个完整气泡（禁把单条消息拆成外层列表多 item）。
- **行数门禁**：生产 `.kt` / `.ts` / `.tsx` **600 硬门**（`.kt` 400 提醒、`*Screen.kt` 250 提醒）；生产 `.rs` **800 硬门**（600 提醒，不含 `#[cfg(test)]`）；测试文件 **800 硬门**。

## 5. 按需导航（查真相认 `design/docs/`，查规则认 `AGENTS.md` / `design/claude/`）

| 任务领域 | 先 Read |
|---|---|
| **Rust 无头核开发** | `core-rs/AGENTS.md` |
| **桌面端（Tauri + React）开发** | `desktop/AGENTS.md` |
| **架构边界 / 依赖 / 存储判据 / 三档围栏** | `design/claude/architecture.md` |
| **UI 规范（跨端通用 + Android Compose）** | `design/claude/ui-rules.md` |
| **构建签名 / 装机 / 门禁豁免 / 代理兜底** | `design/claude/ops.md` |
| **文档分层 / ADR / 按月日志规范** | `design/claude/docs-rules.md` |
| **活文档总目录 / ADR / 模块入口地图** | `design/docs/README.md`、`design/docs/adr/README.md`、`design/filetree/FILETREE.md` |
| **专用模块子规约** | `client/renderengine/CLAUDE.md`、`client/highlight/CLAUDE.md`、`core/knowledge/CLAUDE.md`、`core/workenv/CLAUDE.md` |
