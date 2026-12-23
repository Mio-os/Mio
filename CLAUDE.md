# AGENTS.md — Mio 全局工程规约

各端细则见 `core-rs/AGENTS.md`、`desktop/AGENTS.md` 与 `docs/guides/`。

## 1. 验证命令（改完必跑）

| 范围 | 构建与测试 | 机械门禁 |
|---|---|---|
| **文档、契约与卫生** | `python tools/check_docs_and_contracts.py` · `python tools/test_gates.py` | `./gradlew docGate contractGate hygieneGate`（`pre-commit` 自动跑） |
| **Rust 真核** | `cd core-rs; cargo test --workspace` | `cargo clippy --workspace --all-targets -- -D warnings` |
| **Android** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate` |
| **桌面端** | `cd desktop; pnpm test; pnpm build` | `cd desktop; pnpm check`（23 项门禁 + 真 Sidecar 契约互测） |
| **官网与下载站** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1` · `.\website\scripts\check-stats.ps1` |

## 2. 硬红线

1. **三端 UI 全能力共集 + 能力双表分离**：Android、桌面端与 Web 外壳均实现全平台能力共集，按当前所连节点 `/api/v1/info` 的 `nodeCapabilities` 动态适配显隐，绝不按客户端自身设备写死阉割；窗口/托盘/桌宠/流体云等仅听本机 `shellCapabilities`，绝不混用。
2. **公共核零平台分支**：`core/*` 与 `core-rs/crates/*` 禁止 OS 特例业务；宿主机私有能力一律下沉至 `platform/<os>/*` 与 `core-rs/platforms/<os>/`，启动时经插槽注入。
3. **数据安全与多节点隔离**：三库（`mio.db` / `knowledge.db` / `memory.db`）禁止静默清库，任何 schema 变更必写正式 `Migration` 并单测验证；除 L0 纯内容哈希缓存外，所有状态、缓存与流必须按 `nodeId` 隔离。
4. **权威文档唯一真相**：查当前真实实现只读 `docs/`（见 [docs/README.md](docs/README.md)）；`docs/plans/` 为临时草案区，**严禁作为现态依据或长期参考**。凡改动架构、协议、能力表、数据结构或核心状态机，**必须同提交同步更新对应 `docs/` 文档并通过 `docGate` + `contractGate`**。
5. **代码与交付纪律**：
   - 主干 `main` 已绑定 GitHub 私有远端 `origin`（默认本地验证并提交，推远端须经明确指令或确认；`keystore/`、`website/.env.local` 等敏感凭证绝不入库）；指令即授权，一次做到产物落地 + 机器验证 + 文档同步 + 本地提交（破坏性操作或需拍板处停手）；解释一律**大白话 + 具体例子**，空态默认「暂无」。
   - UI 改动默认交付代码、机器验证与简明验收清单，仅在用户明确要求时接管实测；主聊天列表永远正向 + 单消息单列表项（禁拆多行，按回合聚合单头像/过程并组合续答气泡）。
   - **禁止过度设计与保姆式替用户瞎操心**：按需实现最直接简单的方案，绝不以“怕用户混淆 / 以后可能用到”为由自作聪明隐藏可用入口、阉割选项、替用户做决定或堆砌未要求的重型抽象/兜底；把真实状态与选择权留给用户（安全底线与数据一致性边界除外）。
   - 复杂新设计先上网查行业实践；同问题连打 3 补丁未根治即作废重设计；守卫只设入口一道，属底座缺口直修底座并扫全仓同类；**发现真实 Bug 或复核缺陷一律默认自动闭环**（复现红测 + 扫全仓同类 + 补反例测试/门禁 + 合并归档进 [踩坑防呆手册](docs/guides/pitfalls.md)，**严禁反问用户“要不要登记”**），禁静默吞错、禁丢子进程 `stderr`，详见 [标准开发手册](docs/guides/engineering-standards.md)。
   - 行数硬门：生产 `.kt` / `.ts` / `.tsx` / `.css` ≤ **600**（`.kt` 400 提醒、`*Screen.kt` 250 提醒）；生产 `.rs` ≤ **800**（600 提醒，不含 `#[cfg(test)]`）；测试 ≤ **800**。

## 3. 仓库领地

| 目录 | 职责（模块唯一清单：`settings.gradle.kts`、`core-rs/Cargo.toml`） |
|---|---|
| `core-rs/crates/*` | Rust 唯一正式无头真核（`/api/v1/*` HTTP/SSE + `mio.db`/`knowledge.db`/`memory.db` + 独立服务 / Sidecar / Android `libmio_ffi.so`） |
| `core/*` | Android 客户端薄契约与远程客户层（`model`/`domain`/`server-api`/`remote` 及硬件插头契约；旧 JVM 后端核已正式退役） |
| `core-rs/platforms/*`、`platform/*` | 宿主机私有插头（PRoot/无障碍/CDP 浏览器/OS 沙箱/Win32 UIA/密钥链/JNI 桥） |
| `app/`、`client/`、`feature/` | Android Compose 外壳（`feature/*` 禁互依赖、禁依赖 `:app`） |
| `desktop/`、`examples/plugins/` | Win / macOS / Linux 桌面与 Web 外壳（Tauri 2 + React + TS，托管 Rust Sidecar）+ 官方 Agent Plugins 1.0.0 样例 |
| `website/` | 官方门户与 Cloudflare Workers / R2 / D1 安装包分发站（`mio.minestars.cn`） |
| `docs/`、`tools/`、`.github/` | 权威现态文档、架构决策录（ADR）、机器契约、门禁脚本与 GitHub 协作/CI 配置 |

## 4. 按需深读（渐进披露）

- 项目首页与快速上手：[README.md](README.md)
- 全局架构总图：[ARCHITECTURE.md](ARCHITECTURE.md)
- 权威文档总入口与达成现状：[docs/README.md](docs/README.md)
- 权威协议与机器契约：[docs/specs/api-and-protocol.md](docs/specs/api-and-protocol.md)、[docs/specs/contracts.json](docs/specs/contracts.json)
- 工程指南：[标准开发手册](docs/guides/engineering-standards.md) · [踩坑防呆手册](docs/guides/pitfalls.md) · [架构规则](docs/guides/architecture-rules.md) · [UI 规范](docs/guides/ui-rules.md) · [构建与运维](docs/guides/ops-and-build.md) · [文档治理](docs/guides/docs-governance.md)
- 子领地规约：[core-rs/AGENTS.md](core-rs/AGENTS.md) · [desktop/AGENTS.md](desktop/AGENTS.md) · `client/{renderengine,highlight}/CLAUDE.md` · `core/workenv/CLAUDE.md`
