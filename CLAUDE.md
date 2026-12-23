# AGENTS.md — Mio 开发工作流与工程路由

Mio 是本地优先的全平台 AI Agent 应用：后端由单一 Rust 核心（`core-rs/`）承载，通过 `/api/v1/*` HTTP/SSE 协议驱动 Android（Compose）、Desktop（Tauri 2 + React）与 Web 三套前端外壳。

## 1. 标准开发流程

每次接手任务按以下四步推进，不要跳过摸底直接改代码：

1. **摸底（Explore）**：动代码前先对照下方「任务路由表」，打开对应的 `.agents/skills/*/SKILL.md` 或模块文档，读清目标目录现有实现与公共原语，不凭猜测造轮子。复杂的新设计先上网查成熟的行业实践。
2. **对齐（Plan）**：
   - 单文件或意图明确的局部修改：直接动手，一次做到代码落地、验证、文档同步与本地提交。
   - 跨端协议/表结构变更、多模块重构、交互流程调整或破坏性操作：先用**大白话 + 具体例子**列出改动方案（或建议 `/plan`），等用户拍板后再改。
3. **实现（Implement）**：
   - **直接简单，不替用户瞎操心**：按需写最直接的方案，不为“怕用户搞混 / 以后可能用到”私自隐藏可用入口、阉割选项或堆砌多余抽象，把真实状态和选择权留给用户（真正的鉴权、沙箱与数据一致性边界除外）。
   - **不吞错、不打表层补丁**：错误必须显式返回、记录日志或反馈到界面（门禁会拦截空 `catch` 与丢弃子进程 `stderr`）。同一问题连打 3 次补丁仍未根治时，立即停手回到底座重新设计。
   - **UI 交付边界**：默认空态文案统一为「暂无」；改完 UI 默认交付代码、验证结果与简明验收清单，仅在用户明确要求时接管窗口或真机实测。
4. **验证与经验沉淀（Verify & Learn）**：
   - 按本次改动触及的模块运行第 5 节的对应检查；架构、协议、能力表、表结构或核心状态机有变动时，同提交更新 `docs/` 对应文档。
   - 本地验证通过后直接 `git commit`（`main` 绑定私有远端 `origin`，**未经明确指令不推远端**；`keystore/`、`website/.env.local`、`.env*`、`local.properties` 严禁入库）。
   - 发现真实 Bug 或被用户纠正共性问题时，自动按 `mio-bugfix` 技能闭环并分流经验（能静态拦截的加门禁，属操作步骤的更新 `SKILL.md`，属运行期隐性陷阱的记入 [pitfalls.md](docs/guides/pitfalls.md)，不反问“要不要登记”，也不往本文件堆砌长句）。

## 2. 任务路由表（动工前必读）

| 当你的任务涉及… | 触及目录 / 文件 | 动工前必须先读 |
|---|---|---|
| **界面、组件、主题、动效或前端状态** | `feature/**` · `client/**` · `app/**` · `desktop/src/**` | [.agents/skills/mio-ui/SKILL.md](.agents/skills/mio-ui/SKILL.md)、[DESIGN.md](DESIGN.md)、[ui-rules.md](docs/guides/ui-rules.md)（桌面端加读 [desktop/AGENTS.md](desktop/AGENTS.md)） |
| **HTTP/SSE 接口、DTO、能力枚举、限值或数据库表** | `contracts.json` · `mio-model` · `mio-db` · `mio-server` · `core/remote` · `desktop/src/api` | [.agents/skills/mio-contract/SKILL.md](.agents/skills/mio-contract/SKILL.md)、[api-and-protocol.md](docs/specs/api-and-protocol.md) |
| **新增或修改内置工具、MCP 或插件 API** | `mio-tools` · `mio-kernel` · `mio-plugin` · `examples/plugins` | [.agents/skills/mio-tool/SKILL.md](.agents/skills/mio-tool/SKILL.md)、[docs/tools/README.md](docs/tools/README.md) |
| **排查 Bug、修回归或沉淀复核缺陷** | 全仓任意模块 | [.agents/skills/mio-bugfix/SKILL.md](.agents/skills/mio-bugfix/SKILL.md)、[engineering-standards.md](docs/guides/engineering-standards.md) |
| **编译 `.so`、打 APK / 桌面便携包、真机装包或发官网** | `core-rs/scripts` · `desktop/scripts` · `website/` · `.github/workflows` | [.agents/skills/mio-release/SKILL.md](.agents/skills/mio-release/SKILL.md)、[ops-and-build.md](docs/guides/ops-and-build.md) |
| **查询某个子系统的现行设计或接口链路** | `docs/**` | [ARCHITECTURE.md](ARCHITECTURE.md) → [docs/README.md](docs/README.md)（`docs/plans/` 仅放临时草稿，不作现态依据） |

## 3. 核心架构边界

1. **三端业务共集与能力双表分离**：Android、桌面端与 Web 外壳实现相同的业务功能集，按当前连接节点 `/api/v1/info` 返回的 `nodeCapabilities` 控制业务显隐，不按客户端自身系统写死阉割；窗口栏、托盘、桌宠、流体云等本机宿主特性只看 `shellCapabilities`，两张表不混用。
2. **公共核零平台分支**：`core-rs/crates/*` 与 `core/*` 不写操作系统特判逻辑；平台专有能力（沙箱、浏览器、无障碍、Win32 UIA、密钥链、JNI 桥）统一放在 `core-rs/platforms/<os>/` 与 `platform/<os>/*`，启动时经插槽注入。
3. **数据库迁移与多节点隔离**：三个核心 SQLite 库（`mio.db`、`knowledge.db`、`memory.db`）禁止静默清库，改表结构必须写幂等 `Migration` 与迁移单测；除 L0 纯内容哈希缓存外，客户端所有状态、缓存与流必须按 `nodeId` 隔离。
4. **主聊天列表与文件体积**：主聊天列表保持正向布局、单条消息对应单个列表项（按回合聚合头像与执行过程）；单文件行数上限：生产 `.kt`/`.ts`/`.tsx`/`.css` ≤ **600** 行，生产 `.rs` ≤ **800** 行（不含 `#[cfg(test)]`），测试文件 ≤ **800** 行。

## 4. 仓库目录与子规约

| 目录 | 职责 | 局部规约 |
|---|---|---|
| `core-rs/crates/*` | Rust 无头核心服务（`/api/v1/*` HTTP/SSE、Agent 循环、工具、三库存储、Sidecar / FFI） | [core-rs/AGENTS.md](core-rs/AGENTS.md) |
| `core-rs/platforms/*`、`platform/*` | 各操作系统私有能力适配（OS 沙箱、CDP、Win32 UIA、PRoot、无障碍、JNI 桥） | [architecture-rules.md](docs/guides/architecture-rules.md) |
| `core/*` | Android 客户端数据模型、领域门面与远程通信层（`model` / `domain` / `server-api` / `remote`） | [core/workenv/AGENTS.md](core/workenv/AGENTS.md) |
| `app/`、`client/`、`feature/` | Android Compose 客户端（`feature/*` 之间互不依赖、不依赖 `:app`） | [feature/AGENTS.md](feature/AGENTS.md) · [client/renderengine/AGENTS.md](client/renderengine/AGENTS.md) · [client/highlight/AGENTS.md](client/highlight/AGENTS.md) |
| `desktop/`、`examples/plugins/` | Tauri 2 + React 桌面与 Web 外壳；Agent Plugins 1.0.0 示例插件 | [desktop/AGENTS.md](desktop/AGENTS.md) |
| `website/` | 官网与 Cloudflare Workers / R2 / D1 安装包分发站（`mio.minestars.cn`） | [website/README.md](website/README.md) |
| `docs/`、`tools/` | 现态文档、机器契约（[contracts.json](docs/specs/contracts.json)）与静态校验脚本 | [docs-governance.md](docs/guides/docs-governance.md) |

## 5. 按改动范围运行验证

`git commit` 时 `pre-commit` 会自动执行文档、契约、代码卫生与暂存文件行数检查；开发期按触及模块选跑最快命令：

| 改动范围 | 常规测试与构建 | 静态与架构门禁 |
|---|---|---|
| **文档、契约或 `tools/`** | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py` |
| **Rust 核心 (`core-rs/`)** | `cd core-rs; cargo test --workspace`（单包用 `-p <crate>`） | `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings` |
| **Android (`app/` · `client/` · `feature/` · `core/`)** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate` |
| **桌面端 (`desktop/`)** | `cd desktop; pnpm check`（含类型、24 项门禁、单测与真 Sidecar 互测） | `cd desktop; pnpm build` |
| **官网 (`website/`)** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` |
