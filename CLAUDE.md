# AGENTS.md

Mio 是本地优先的全平台 AI Agent 系统：后端由单一无头 Rust 运行时（`core-rs/`）承载，通过 `/api/v1/*` HTTP/SSE 协议驱动 Android（Jetpack Compose）、Desktop（Tauri 2 + React）与 Web 客户端。

## 1. 研发工作流与边界铁律

### 核心执行边界（最高优先级）
- **严格范围锁（Scope Lock）**：只允许修改完成用户当前指令所必需的文件与逻辑，**严禁顺手修改或“优化”用户未提及的页面、模块与交互**。
- **用户自有 UI 设计与视觉冻结（Visual Freeze）**：项目的视觉风格与布局由用户自己把控。**严禁调用任何外部第三方 UI 设计/审计技能（如 `impeccable`、`web-design-guidelines`、`emil-design-eng` 等）擅自重设计界面，严禁拿通用无障碍尺寸（如强制 44px/48dp）或极端大字号折行去改动现有紧凑布局**。凡非用户明确要求改外观的任务（如性能优化、底层解耦、修逻辑 Bug），必须保持现有界面尺寸、间距、圆角、配色与排版**像素级不变**。

### A. 新功能研发、能力扩展与跨模块重构（执行 `mio-feature` 流程）
1. **外部调研**：先联网搜索最新官方文档、协议规范与成熟工程实践，不依赖模型静态记忆推断 API 用法。
2. **源码与边界评估**：对照现有接口、Trait 与现有组件原语评估接入路径；跨层边界通过显式契约解耦，单模块私有细节保持内部封闭。
3. **方案评审**：在 `docs/plans/` 编写简明设计简报并明确改动文件边界；涉及协议、数据库 Schema 或界面交互变更时先与用户确认方案。
4. **分阶段实现与增量编译**：按依赖顺序分阶段编码，**每完成一阶段立即编译并跑通定向测试**，通过后再进入下一阶段。
5. **全仓构建验证**：全部阶段完成后，对受影响的各端（`core-rs`、Android、Desktop 及契约/文档门禁）执行完整编译与测试。
6. **限定范围的缺陷审查（Diff-Scoped Audit，最多 2 轮）**：**仅针对本次任务目标与本次 `git diff` 改动范围**核查客观功能缺陷（编译失败、崩溃、并发死锁/泄漏、数据错乱、多节点串台、本次引入的回归）。**严禁做脱离本次改动的全仓漫游挑刺，严禁在审查轮追加主观 UI/UX 调整**；审查修复最多不超过 2 轮，确认本次改动零客观缺陷后清理临时草稿、同步 `docs/` 并提交。

### B. 明确的单点修复与局部微调
1. 按下方「任务路由表」核实目标代码上下文，直接实施最小化修改（同一问题连续 3 次局部修补未解决时，停止表层特判，回到基础层重新设计）。
2. 运行受影响模块的测试与门禁，自查本次 `git diff` 无回归后同步文档并提交（若是 Bug 修复，按 `mio-bugfix` 补充回归测试与经验归档）。

> **仓库与交付约定**：主干 `main` 绑定私有远端 `origin`，默认仅在本地验证并执行 `git commit`，**未经明确指令不执行 `git push`**；`keystore/`、`website/.env.local`、`.env*`、`local.properties` 严禁入库。客户端默认空状态文案为「暂无」；UI 变更默认交付代码与门禁结果，仅在用户明确要求时接管窗口或真机测试。所有对外文档采用严谨平实的工程技术表述，不照搬口语类比或堆砌修辞口号。

## 2. 任务路由表（编码前必读）

| 任务类型 | 触及路径 | 动工前必须加载的技能与文档 |
|---|---|---|
| **新功能设计、平台能力扩展或跨模块重构** | 跨模块 / 新增模块 | [.agents/skills/mio-feature/SKILL.md](.agents/skills/mio-feature/SKILL.md)、[ARCHITECTURE.md](ARCHITECTURE.md) |
| **客户端界面接入（严格复用既有组件，禁擅自改设计）** | `feature/**` · `client/**` · `app/**` · `desktop/src/**` | Android 读 [feature/AGENTS.md](feature/AGENTS.md) 与 [ui-rules.md](docs/guides/ui-rules.md)；桌面端读 [desktop/AGENTS.md](desktop/AGENTS.md) |
| **HTTP/SSE 接口、DTO、能力枚举、限值或 SQLite 表结构** | `contracts.json` · `mio-model` · `mio-db` · `mio-server` · `core/remote` · `desktop/src/api` | [.agents/skills/mio-contract/SKILL.md](.agents/skills/mio-contract/SKILL.md)、[api-and-protocol.md](docs/specs/api-and-protocol.md) |
| **新增或修改内置工具、MCP 运行时或插件 API** | `mio-tools` · `mio-kernel` · `mio-plugin` · `examples/plugins` | [.agents/skills/mio-tool/SKILL.md](.agents/skills/mio-tool/SKILL.md)、[docs/tools/README.md](docs/tools/README.md) |
| **缺陷排查、回归修复或复核问题闭环** | 全仓任意模块 | [.agents/skills/mio-bugfix/SKILL.md](.agents/skills/mio-bugfix/SKILL.md)、[engineering-standards.md](docs/guides/engineering-standards.md) |
| **原生库编译、安装包构建、真机部署或官网发版** | `core-rs/scripts` · `desktop/scripts` · `website/` · `.github/workflows` | [.agents/skills/mio-release/SKILL.md](.agents/skills/mio-release/SKILL.md)、[ops-and-build.md](docs/guides/ops-and-build.md) |
| **查询子系统现行设计与调用链路** | `docs/**` | [ARCHITECTURE.md](ARCHITECTURE.md) → [docs/README.md](docs/README.md)（`docs/plans/` 仅存临时方案，不作现态依据） |

## 3. 核心架构约束

1. **模块化契约与封装边界**：运行时与客户端通过 `/api/v1/*` 协议解耦，核心与操作系统能力通过 `PlatformAdapters` Trait 解耦，业务视图与主题通过现有设计系统组件与令牌解耦。跨模块边界禁止硬编码具体实现分支；单模块或单组件私有细节保持内部封闭，不向全局契约泄漏。
2. **宿主能力对齐与双能力表分离**：功能层对齐用户在宿主设备上的真实可操作范围，执行授权由权限策略独立控制，不在业务层预设冗余阉割。三端客户端实现完整业务功能共集，业务显隐仅看所连节点的 `nodeCapabilities`；窗口、托盘、桌宠、流体云等宿主特性仅看本机 `shellCapabilities`。
3. **数据库无损迁移与多节点隔离**：核心 SQLite 库（`mio.db`、`knowledge.db`、`memory.db`）禁止静默清库，Schema 变更必须编写幂等 `Migration` 与迁移单测；除 L0 纯内容哈希缓存外，客户端所有状态、缓存与订阅流均按 `nodeId` 隔离。
4. **错误处理、聊天布局与文件体积**：禁止静默吞错或丢弃子进程 `stderr`。主聊天时间线保持正向列表与按回合聚合（Android 拍平为独立回合顶栏行、严格按过程块拆分的 TG 积木气泡行、长正文无缝切片行与回合底栏行，Desktop 按回合单头像内联渲染）。单文件行数上限：生产 `.kt`/`.ts`/`.tsx`/`.css` ≤ **600** 行，生产 `.rs` ≤ **800** 行（不含 `#[cfg(test)]`），测试文件 ≤ **800** 行。

## 4. 目录结构与子模块规约

| 目录 | 职责 | 模块规约 |
|---|---|---|
| `core-rs/crates/*` | Rust 无头核心运行时（HTTP/SSE 服务、Agent 循环、工具、插件/MCP、SQLite 存储、FFI） | [core-rs/AGENTS.md](core-rs/AGENTS.md) |
| `core-rs/platforms/*`、`platform/*` | 操作系统能力适配层（OS 沙箱、CDP 浏览器、Win32 UIA、PRoot、无障碍、JNI 桥） | [architecture-rules.md](docs/guides/architecture-rules.md) |
| `core/*` | Android 客户端数据模型、领域接口与远程通信层（`model` / `domain` / `server-api` / `remote`） | [core/workenv/AGENTS.md](core/workenv/AGENTS.md) |
| `app/`、`client/`、`feature/` | Android Compose 客户端（`feature/*` 模块间互不依赖且不依赖 `:app`） | [feature/AGENTS.md](feature/AGENTS.md) · [client/renderengine/AGENTS.md](client/renderengine/AGENTS.md) · [client/highlight/AGENTS.md](client/highlight/AGENTS.md) |
| `desktop/`、`examples/plugins/` | Tauri 2 + React 桌面与 Web 客户端；Agent Plugins 1.0.0 官方示例插件 | [desktop/AGENTS.md](desktop/AGENTS.md) |
| `website/` | 产品官网与 Cloudflare Workers / R2 / D1 安装包分发平台（`mio.minestars.cn`） | [website/README.md](website/README.md) |
| `docs/`、`tools/` | 权威现态文档、机器契约（[contracts.json](docs/specs/contracts.json)）与自动化校验门禁 | [docs-governance.md](docs/guides/docs-governance.md) |

## 5. 验证命令

本地 `git commit` 时 `pre-commit` 会自动执行文档、契约、代码卫生与暂存文件行数检查：

| 范围 | 构建与测试 | 静态检查与架构门禁 |
|---|---|---|
| **文档、契约与门禁脚本** | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py` · `python tools/test_doc_gate.py` |
| **Rust 核心 (`core-rs/`)** | `cd core-rs; cargo test --workspace`（单包 `-p <crate>`） | `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings` |
| **Android (`app/` · `client/` · `feature/` · `core/`)** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate` |
| **Desktop / Web (`desktop/`)** | `cd desktop; pnpm check` | `cd desktop; pnpm build` |
| **官网 (`website/`)** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` |
