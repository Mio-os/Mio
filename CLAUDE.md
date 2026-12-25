# AGENTS.md

Mio 是本地优先的全平台 AI Agent 系统：单一无头 Rust 后端（`core-rs/`）经 `/api/v1/*` HTTP/SSE 驱动 Android（Compose）、Desktop（Tauri 2 + React）与 Web 客户端。

## 1. 已定案架构（禁止改动，排查 Bug 时亦禁止提议推翻）

以下五项是已定稿的系统基石。无论是做新功能、性能优化还是修顽固 Bug，**只能在这些定案框架内定位具体问题，严禁修改或提议替换它们**：

1. **主聊天正向列表与追底状态机锁死**：Android 与 Desktop 主聊天**永久固定为正向列表**（严禁使用或提议 `reverseLayout = true` / `flex-col-reverse`，受 `hygieneGate[H20]` 物理拦截），并**永久沿用既有滚动/追底状态机**（Android `ScrollPhase` + `MessageScrollController` + `StickToBottomSpring` + `TopStageAnchor` + 6 类原生 `ChatTimelineRow` 拍平积木行；Desktop `useTimelineScroll` + `FollowState`）。排查卡顿、抽搐或跳滚时，**只准在现有框架内查主线程帧耗时、缓存失配、动画冲突与参数，严禁提议换掉状态机或恢复气泡内二次虚拟化**。
2. **UI 视觉冻结与设计主权**：界面风格、紧凑控件尺寸、间距、圆角与排版由用户亲自定稿。凡非用户明确要求改外观的任务（性能优化、底层解耦、修逻辑 Bug）**必须保持像素级不变**；严禁调用第三方 UI 设计技能（如 `impeccable` 等），严禁拿 `44px/48dp` 触控热区或大字号折行去改既有布局。
3. **修改范围锁死（Scope Lock）**：只允许修改完成当前指令所必需的文件，严禁顺手“优化”未点名的页面、组件或交互。
4. **单一 Rust 后端 + 双能力表分离**：`core-rs/` 是唯一后端，公共核（`core-rs/crates/*`、`core/*`）零 OS 特判（经 `PlatformAdapters` 注入）。业务显隐只看节点 `nodeCapabilities`，窗口/托盘/桌宠/流体云只看本机 `shellCapabilities`，严禁混用或按客户端设备写死阉割。
5. **SQLite 三库无损迁移 + `nodeId` 隔离**：`mio.db` / `knowledge.db` / `memory.db` 禁止静默清库，改表必写幂等 `Migration` + 单测；除纯内容哈希 L0 缓存外，客户端一切状态、缓存与流按 `nodeId` 隔离。

## 2. 任务路由表（动代码前必先打开对应文件）

| 任务场景 | 触及路径 | 动工前必读（按路径强触发） |
|---|---|---|
| **主聊天列表、流式出字、气泡渲染或滚动追底** | `feature/chat/**` · `client/contentui/**` · `desktop/src/features/chat/**` | [feature/chat/AGENTS.md](feature/chat/AGENTS.md)、[chat-render-and-playout.md](docs/clients/chat-render-and-playout.md) |
| **其他客户端页面与主题控件接入** | `feature/**` · `client/**` · `app/**` · `desktop/src/**` | Android 读 [feature/AGENTS.md](feature/AGENTS.md) + [ui-rules.md](docs/guides/ui-rules.md)；桌面端读 [desktop/AGENTS.md](desktop/AGENTS.md) |
| **新功能设计、平台能力扩展或跨模块重构** | 跨模块 / 新增模块 | [.agents/skills/mio-feature/SKILL.md](.agents/skills/mio-feature/SKILL.md)、[ARCHITECTURE.md](ARCHITECTURE.md) |
| **HTTP/SSE 接口、DTO、能力枚举、限值或 SQLite 表** | `contracts.json` · `mio-model` · `mio-db` · `mio-server` · `core/remote` · `desktop/src/api` | [.agents/skills/mio-contract/SKILL.md](.agents/skills/mio-contract/SKILL.md)、[api-and-protocol.md](docs/specs/api-and-protocol.md) |
| **内置工具、MCP 运行时或插件 API** | `mio-tools` · `mio-kernel` · `mio-plugin` · `examples/plugins` | [.agents/skills/mio-tool/SKILL.md](.agents/skills/mio-tool/SKILL.md)、[docs/tools/README.md](docs/tools/README.md) |
| **排查 Bug、修回归或沉淀缺陷** | 全仓任意模块 | [.agents/skills/mio-bugfix/SKILL.md](.agents/skills/mio-bugfix/SKILL.md)（触及聊天模块必须同读 [feature/chat/AGENTS.md](feature/chat/AGENTS.md)） |
| **编译 `.so`、打安装包、真机装机或官网发版** | `core-rs/scripts` · `desktop/scripts` · `website/` · `.github/workflows` | [.agents/skills/mio-release/SKILL.md](.agents/skills/mio-release/SKILL.md)、[ops-and-build.md](docs/guides/ops-and-build.md) |

## 3. 工作流与交付约束

- **联网查机制，不推翻定案**：联网搜索只用于核实外部 API、框架底层机制（如 Compose 阴影缓存、协议字段），**绝不允许搬网上通用教程去推翻第 1 节的已定案架构**；连修未果时深挖现有架构下的真实瓶颈（帧耗时、死分支、竞态），同样不得推翻已定案架构。
- **新功能六步闭环（`mio-feature`）**：联网查 API → 结合源码与模块化契约评估（接口最小化，单件细节私有） → `docs/plans/` 写简明方案对齐 → 分阶段编码且每阶段编译测试 → 全仓关联端构建校验 → **仅针对本次 `git diff` 查客观硬故障（最多 2 轮封顶，禁全仓漫游挑刺）**。
- **代码硬底线**：禁止空 `catch` 吞错或丢弃子进程 `stderr`；生产 `.kt`/`.ts`/`.tsx`/`.css` ≤ **600** 行，生产 `.rs` ≤ **800** 行（不含 `#[cfg(test)]`），测试 ≤ **800** 行；空状态文案统一为「暂无」。
- **提交与边界**：本地门禁通过后 `git commit`（**未经明确指令禁 `git push`**；`keystore/`、`website/.env.local`、`.env*`、`local.properties` 禁入库）；UI 默认交付代码与门禁结果，仅在明确要求时接管窗口或真机；正式文档使用客观工程术语，不搬口语类比。
- **子目录规约索引**：[core-rs/AGENTS.md](core-rs/AGENTS.md) · [desktop/AGENTS.md](desktop/AGENTS.md) · [feature/AGENTS.md](feature/AGENTS.md) · [feature/chat/AGENTS.md](feature/chat/AGENTS.md) · [client/renderengine/AGENTS.md](client/renderengine/AGENTS.md) · [client/highlight/AGENTS.md](client/highlight/AGENTS.md) · [core/workenv/AGENTS.md](core/workenv/AGENTS.md) · [docs/README.md](docs/README.md)。

## 4. 验证命令

| 范围 | 构建与测试 | 静态检查与架构门禁 |
|---|---|---|
| **文档、契约与门禁脚本** | `python tools/check_docs_and_contracts.py` | `python tools/test_gates.py` · `python tools/test_doc_gate.py` |
| **Rust 核心 (`core-rs/`)** | `cd core-rs; cargo test --workspace`（单包 `-p <crate>`） | `cd core-rs; cargo clippy --workspace --all-targets -- -D warnings` |
| **Android (`app/` · `client/` · `feature/` · `core/`)** | `./gradlew :app:compileDebugKotlin :core:remote:test` | `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate` |
| **Desktop / Web (`desktop/`)** | `cd desktop; pnpm check` | `cd desktop; pnpm build` |
| **官网 (`website/`)** | `cd website; pnpm.cmd test; pnpm.cmd build` | `.\website\scripts\publish-release.ps1 -DryRun` |
