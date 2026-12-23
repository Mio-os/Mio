# AGENTS.md

Mio 是本地优先的全平台 AI Agent 系统：后端由单一无头 Rust 运行时（`core-rs/`）承载，通过 `/api/v1/*` HTTP/SSE 协议驱动 Android（Jetpack Compose）、Desktop（Tauri 2 + React）与 Web 客户端。

## 1. 研发工作流

根据任务规模按以下两档流程执行（所有对外文档必须采用严谨、平实的工程技术表述，禁止直接照搬口语类比或堆砌修辞口号；与用户对话解释时保持简明直白并结合具体示例）：

### A. 新功能研发、能力扩展与跨模块重构（执行 `mio-feature` 六阶段闭环）
1. **外部调研**：先通过联网搜索查阅最新官方文档、协议规范与成熟工程实践，不依赖模型静态记忆推断 API 用法。
2. **源码与边界评估**：对照现有模块接口、Trait 与公共组件原语评估接入路径；跨层边界使用显式接口解耦，模块独有细节保持内部私有，避免硬编码耦合或过度抽象。
3. **方案评审**：在 `docs/plans/` 编写简明设计简报并复核接口与隔离边界；涉及协议、数据库 Schema 或核心交互变更时先与用户确认方案。
4. **分阶段实现与增量编译**：按依赖顺序分阶段编码，**每完成一阶段立即编译并跑通定向测试**，通过后再进入下一阶段。
5. **全仓全量构建验证**：全部阶段完成后，对全仓所有相关端（`core-rs` 全 Workspace、Android、Desktop 及契约/文档门禁）执行完整编译与测试。
6. **零缺陷收敛审查（Clean-Pass Gate）**：全盘审查错误处理、资源/进程生命周期、多节点隔离、能力门控与主题兼容性。**凡本轮发现任何缺陷，修复并补齐测试后必须重新开启下一轮完整审查；直至新一轮审查零问题通过，方可清理临时草稿、同步 `docs/` 现态文档并提交。**

### B. 明确的单点修复与局部微调
1. 按下方「任务路由表」阅读对应技能或模块文档，核实目标代码上下文。
2. 直接实施最小化修改（同一问题连续 3 次局部修补未解决时，停止表层特判，回到基础层重新设计）。
3. 运行受影响模块的测试与门禁，完成一轮完整自审确认零遗留问题后同步文档并提交（若是 Bug 修复，按 `mio-bugfix` 自动完成回归测试与经验分流）。

> **仓库与交付约定**：主干 `main` 绑定私有远端 `origin`，默认仅在本地验证并执行 `git commit`，**未经明确指令不执行 `git push`**；`keystore/`、`website/.env.local`、`.env*`、`local.properties` 严禁入库。客户端默认空状态文案为「暂无」；UI 变更默认交付代码、门禁结果与验收要点，仅在用户明确要求时接管窗口或真机测试。

## 2. 任务路由表（编码前必读）

| 任务类型 | 触及路径 | 动工前必须加载的技能与文档 |
|---|---|---|
| **新功能设计、平台能力扩展或跨模块重构** | 跨模块 / 新增模块 | [.agents/skills/mio-feature/SKILL.md](.agents/skills/mio-feature/SKILL.md)、[ARCHITECTURE.md](ARCHITECTURE.md) |
| **客户端界面、组件、主题样式或前端状态** | `feature/**` · `client/**` · `app/**` · `desktop/src/**` | [.agents/skills/mio-ui/SKILL.md](.agents/skills/mio-ui/SKILL.md)、[DESIGN.md](DESIGN.md)、[ui-rules.md](docs/guides/ui-rules.md)（桌面端加读 [desktop/AGENTS.md](desktop/AGENTS.md)） |
| **HTTP/SSE 接口、DTO、能力枚举、限值或 SQLite 表结构** | `contracts.json` · `mio-model` · `mio-db` · `mio-server` · `core/remote` · `desktop/src/api` | [.agents/skills/mio-contract/SKILL.md](.agents/skills/mio-contract/SKILL.md)、[api-and-protocol.md](docs/specs/api-and-protocol.md) |
| **新增或修改内置工具、MCP 运行时或插件 API** | `mio-tools` · `mio-kernel` · `mio-plugin` · `examples/plugins` | [.agents/skills/mio-tool/SKILL.md](.agents/skills/mio-tool/SKILL.md)、[docs/tools/README.md](docs/tools/README.md) |
| **缺陷排查、回归修复或复核问题闭环** | 全仓任意模块 | [.agents/skills/mio-bugfix/SKILL.md](.agents/skills/mio-bugfix/SKILL.md)、[engineering-standards.md](docs/guides/engineering-standards.md) |
| **原生库编译、安装包构建、真机部署或官网发版** | `core-rs/scripts` · `desktop/scripts` · `website/` · `.github/workflows` | [.agents/skills/mio-release/SKILL.md](.agents/skills/mio-release/SKILL.md)、[ops-and-build.md](docs/guides/ops-and-build.md) |
| **查询子系统现行设计与调用链路** | `docs/**` | [ARCHITECTURE.md](ARCHITECTURE.md) → [docs/README.md](docs/README.md)（`docs/plans/` 仅存临时方案，不作现态依据） |

## 3. 核心架构约束

1. **模块化契约与封装边界**：运行时与客户端通过 `/api/v1/*` 协议解耦，核心与操作系统能力通过 `PlatformAdapters` Trait 解耦，业务视图与视觉风格通过设计系统组件与语义令牌解耦。跨模块边界禁止硬编码具体实现分支；单模块或单组件私有细节保持内部封闭，不向全局契约泄漏。
2. **宿主能力对齐与双能力表分离**：功能层对齐用户在宿主设备上的真实可操作范围，执行授权由权限策略独立控制，不在业务层预设冗余阉割。三端客户端实现完整业务功能共集，业务显隐仅看所连节点的 `nodeCapabilities`；窗口、托盘、桌宠、流体云等宿主特性仅看本机 `shellCapabilities`。
3. **数据库无损迁移与多节点隔离**：核心 SQLite 库（`mio.db`、`knowledge.db`、`memory.db`）禁止静默清库，Schema 变更必须编写幂等 `Migration` 与迁移单测；除 L0 纯内容哈希缓存外，客户端所有状态、缓存与订阅流均按 `nodeId` 隔离。
4. **错误处理、聊天布局与文件体积**：禁止静默吞错或丢弃子进程 `stderr`。主聊天时间线保持正向列表与单消息单列表项（按回合聚合头像与执行过程）。单文件行数上限：生产 `.kt`/`.ts`/`.tsx`/`.css` ≤ **600** 行，生产 `.rs` ≤ **800** 行（不含 `#[cfg(test)]`），测试文件 ≤ **800** 行。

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
