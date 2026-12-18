---
title: 三层工作区配置（全局 → 工作区默认 → 创建即独立会话副本）与安卓纯平顶栏重构 ExecPlan
status: completed
owner: core-rs + core + feature:chat + feature:tools + desktop
updated: 2026-12-18
---

# ExecPlan: 三层工作区配置 + 创建即独立副本 + 安卓纯平顶栏

## Purpose / Big Picture
彻底根治跨工作区会话串台、未落户新会话篡改全局默认、`NewChatDto` 默认值反向冲毁 11 项全局配置与双核不一致等 `[P0]`/`[P1]` 缺陷，同时按用户确认移除安卓聊天页顶部渐隐遮罩恢复纯平通透。

交付后可被客观验证的结果：
1. **三层配置 + Copy-on-Create 独立会话副本**：数据层采用 `GlobalDefaults → Workspace[W].defaults → Materialized SessionConfigSnapshot`（零 SQLite 建表迁移，直接复用既有 `agent_config` 表 `scope = 'WORKSPACE'`），会话一旦落户即固化为完整扁平的 Class A 独立副本，后续修改全局或工作区默认绝不倒改老会话，也不击穿老会话 Prompt 缓存；Class B（服务商凭据、全局 MCP 总开关、全局 `deny` 规则、工作区实时文件/`AGENTS.md`、删模型温和回退）保持运行期活查。
2. **空白新会话临时草稿 + 一键设为本工作区默认 + 沿用上次模型**：空白新会话（`sessionId == null`）按 `(nodeId, workspaceId)` 持有稀疏草稿覆写，未触碰字段实时跟随 `effectiveWorkspaceDefault(wsId)`，模型沿用上次选中的 `chatModelId`；修改工具/预设/绑定/工作环境**绝不写入 `GLOBAL`**，提供一键「设为本工作区默认」与「恢复默认」按钮。
3. **工作区与会话强耦合**：安卓和桌面端切/建/删工作区均原子切换/清空 `selectedSessionId` 与 `assistantId`（零跨工作区左右脑分裂），桌面端 `createWorkspace` 收口走 `selectSession(null)`，安卓按 `nodeId` 持久化 `currentWorkspaceId`。
4. **强类型稀疏草稿协议与双核对齐**：`NewChatDto` 增加显式 `workspaceId` 与稀疏 `draftConfig`（严格校验 Class A 白名单与 4 类脏输入），彻底终结 `ServerProtocol.json`（`encodeDefaults = true`）反向覆盖全局配置，消灭 Rust 偷塞 `"a1"` 助手与 JVM `resetConfigToGlobal` 抹掉 `workspaceId` 的漂移。
5. **安卓纯平顶栏（方案 A）**：彻底删除 `ChatTopBarScrim` 与 `computeChatTopScrimStops`，恢复纯平通透滚动。

## Progress
- [x] (2026-12-18 18:10) 独立 `ruthless-reviewer` 定位全部 6 个 `[P0]`/`[P1]` 与顶栏 `[P2]` 根因。
- [x] (2026-12-18 18:28) 独立 `prior-art-auditor` 完成 Claude Code / Codex / Cursor / OpenCode / Cherry Studio / LibreChat / Open WebUI 行业先例云端实查并签发 `CLEARED_WITH_MODIFICATIONS` + 7 条护栏。
- [x] (2026-12-18 18:30) 用户拍板锁定 3 项产品决策：顶部选方案 A（去渐隐纯平）；空白新会话选临时草稿 + 一键设为本工作区默认；新会话模型沿用上次使用模型。
- [x] (2026-12-18 18:32) 建立本活文档 ExecPlan。
- [x] (2026-12-18 18:55) Milestone 1: Rust 真核（`mio-model` / `mio-db` / `mio-kernel` / `mio-server`）三层配置、Workspace Defaults API、Copy-on-Create 快照与 Class A 4 态脏输入校验 + 单测。
- [x] (2026-12-18 19:02) Milestone 2: 单源 TS 契约重生成（`generate_ts_contracts.py`）、`full_surface_registry.json` & `api-and-protocol.md` 更新 + JVM 核（`core/*`）1:1 对齐 + 双核互测。
- [x] (2026-12-18 19:14) Milestone 3: 安卓端纯平顶栏（删 `ChatTopBarScrim`）、工作区-会话强耦合与持久化、空白新会话稀疏草稿 + 「设为本工作区默认」UX + 单测。
- [x] (2026-12-18 19:14) Milestone 4: 桌面端 `createWorkspace` 完整清场、三层配置与草稿 + 「设为当前工作区默认」UX + `vitest` 单测。
- [x] (2026-12-18 19:46) Milestone 5: 按 `release-binaries-and-android-so` 重编最新 `mio-server-rs.exe` 与 16KB 对齐 Release `libmio_ffi.so`，全仓门禁绿灯。
- [x] (2026-12-18 20:03) Milestone 6: 独立 `ruthless-reviewer` 三轮复审签字 `PASS`（0 P0 / 0 P1）+ 打新 Release APK (`mio-release-20261218-19-53.apk`) 安装真机 `ZSOVCETOU8RGSO69` 实测验收（纯平顶栏截屏 + 嵌入式 Rust FFI 跨工作区隔离与 400 拒收 + 零残留清理）。
- [x] (2026-12-18 20:05) Milestone 7: 沉淀防坑手册 `docs/guides/pitfalls.md`，归档 ExecPlan 至 `docs/exec-plans/completed/`，通过 `pre-commit` 本地提交至 `main`。

## Surprises & Discoveries
- Observation: `agent_config` 表在 Rust 与 Room 中主键就是 `(scope, owner_id)`，且 `scope` 无 SQL `CHECK` 约束，新增 `scope = 'WORKSPACE'` 实现零 SQLite Schema 迁移、100% 双核字节级兼容。
  Evidence: `core-rs/crates/mio-db/src/schema.rs:92-100`、`core-rs/crates/mio-db/src/sessions_db.rs:463-504`。
- Observation: 普通会话行在 Rust `sessions_db.rs:493-501` 约定 `baseline_json = NULL, baseline_source_json = NULL` 并把完整配置写入 `overrides_json`；因此 JVM `AgentConfigRows.kt` 对新建/更新的 `SESSION` 行直接落盘完整 `SessionConfig` 快照（取消 `patchAgainst` 删除同值键），即可与 Rust 实现 100% 字节级一致的 Copy-on-Create 独立副本。
  Evidence: `core-rs/crates/mio-db/src/sessions_db.rs:493-501`、`core/repository/src/main/java/com/mine/mio/core/repository/AgentConfigRows.kt:79-107`。
- Observation: `ChatViewStateStore` 已具备按 `nodeId` 物理分桶的 SharedPreferences 持久化能力，直接补充 `readLastWorkspaceId` / `writeLastWorkspaceId` 即可与桌面端 `readNodeLastWorkspaceId` 1:1 对齐。
  Evidence: `feature/chat/src/main/java/com/mine/mio/feature/chat/viewstate/ChatViewStateStore.kt:11-45`。

## Decision Log
- Decision: 采用三层配置（`GlobalDefaults → Workspace[W].defaults → Copy-on-Create Session 独立副本`）取代原有二层实时继承。
  Rationale: `prior-art-auditor` 判定原二层实时继承为 `[REJECTED · PROVEN-ANTIPATTERN]`（Open WebUI 线上 Bug 簇 + Anthropic Prompt Caching 100% 缓存击穿）；3 层 + Copy-on-Create 获 `[UPGRADE · OFFICIAL-PRIMITIVE]` + `[APPROVED · INDUSTRY-STANDARD]` 放行，并由 Class A（快照）/ Class B（基础设施与安全底线活查）区分防踩 `CherryHQ#22571` 与安全绕过。
  Date: 2026-12-18
- Decision: 未发消息的新会话页（`sessionId == null`）默认修改按 `(nodeId, workspaceId)` 隔离的稀疏草稿，并提供一键「设为本工作区默认」与「恢复默认」动作（`[INNOVATION · NOVEL-WITH-GUARDRAILS]`）。
  Rationale: 用户选定 A1；吸收 Claude Code 双作用域交互优点，同时避开 `openai/codex#26579` 静默写穿污染和 Blank-Session Reuse 陈旧快照问题。
  Date: 2026-12-18
- Decision: 新建会话聊天模型沿用上次使用模型（`currentModelId`），其余未在草稿改动的 Class A 字段从 `effectiveWorkspaceDefault(wsId)` 带入；空白 `assistantId` 不再由 Rust 偷塞 `"a1"`。
  Rationale: 用户选定 A2；对齐“新建会话只拷贝模型”手感并修复双核助手挂载漂移。
  Date: 2026-12-18
- Decision: 删除 `ChatTopBarScrim` 与 `computeChatTopScrimStops`（方案 A）。
  Rationale: 用户选定 1-A，彻底消除顶部渐隐雾带及壁纸模式下的背景色幕布。
  Date: 2026-12-18

## Context and Orientation
- **Rust 真核**：`core-rs/crates/mio-model/src/protocol.rs`（单源 DTO）、`core-rs/crates/mio-db/src/sessions_db.rs`（`agent_config` 读写与 Class A 校验）、`core-rs/crates/mio-kernel/src/kernel_sessions.rs`（`create_session` Copy-on-Create）、`core-rs/crates/mio-kernel/src/effective_config.rs`（会话与工作区配置合并）、`core-rs/crates/mio-server/src/routes/workenv.rs`（`/workspaces/{id}/config` 与 `/config/reset`）及 `sessions.rs`（`put_session_config` / `reset_session_config`）。
- **契约与注册表**：`tools/codegen/generate_ts_contracts.py`、`desktop/src/api/generated/mioModel.generated.ts`、`docs/specs/full_surface_registry.json`、`docs/specs/api-and-protocol.md`。
- **JVM 核**：`core/model/src/main/java/com/mine/mio/core/model/{ConfigScope,AgentConfigLayer}.kt`、`core/server-api/src/main/java/com/mine/mio/core/server/api/CoreDtos.kt`、`core/domain/src/main/java/com/mine/mio/core/domain/{ChatSelection,repository/ConfigRepository,session/SessionConfigAccess,session/SessionContracts}.kt`、`core/repository/src/main/java/com/mine/mio/core/repository/{AgentConfigRows,ConfigRepositoryImpl,SessionRepositoryImpl}.kt`、`core/remote/src/main/java/com/mine/mio/core/remote/RemoteCoreRepositories.kt`、`core/runtime/src/main/java/com/mine/mio/core/runtime/RuntimeSessionSend.kt`、`core/server/src/main/java/com/mine/mio/core/server/routes/WorkEnvRoutes.kt`。
- **安卓端**：`feature/chat/src/main/java/com/mine/mio/feature/chat/component/{ChatTopBar,ChatScaffoldContent}.kt`、`feature/chat/src/main/java/com/mine/mio/feature/chat/{ChatDrawerViewModel,ChatDrawer,ChatGenerationHost,ChatGenerationHostActions,ChatSendCoordinator,ChatScreen,ChatScreenModel,SessionConfigScreen,viewstate/ChatViewStateStore}.kt`、`feature/tools/src/main/java/com/mine/mio/feature/tools/SessionLocalToolsViewModel.kt`。
- **桌面端**：`desktop/src/api/{httpMioClient,socketContract,mioClient}.ts`、`desktop/src/store/{chatStore,chatStateTypes,chatSessionConfigActions,chatMessageActions,chatServerEvents}.ts`、`desktop/src/features/chat/composer/sessionConfig/{SessionConfigModal,SessionToolsTab,SessionBindingTab,SessionCompressTab}.tsx`。

## Plan of Work & Concrete Steps
1. **Rust 单源模型与 DB/Kernel/Server**：
   - 在 `mio-model/src/protocol.rs` 新增 `WorkspaceConfigDto`，扩展 `NewChatDto`（`workspace_id`、`draft_config`），新增 Class A 配置键白名单与 4 态脏输入净化器。
   - 在 `mio-db/src/sessions_db.rs` 实现 `get_workspace_config_overrides`、`get_effective_workspace_config`、`put_workspace_config`、`reset_workspace_config`、`delete_workspace_config`，更新 `reset_session_config` 按目标会话所属工作区有效默认重新物化完整快照。
   - 在 `mio-kernel/src/kernel_sessions.rs` 改造 `create_session`：基于 `effectiveWorkspaceDefault(ws_id)` + `draft_config`（显式空数组/空串/`false` 均覆盖）+ `model_id` 物化完整扁平 Class A 快照；废弃空 `assistant_id` 强塞 `"a1"`；在 `workenv.rs` 新增 `GET/PUT /workspaces/{id}/config` 与 `POST /workspaces/{id}/config/reset` 并在删除工作区时清掉其 `WORKSPACE` 配置行；在 `sessions.rs` 确保 `put_session_config` 维持完整物化快照并保留 `workspaceId`。
   - 跑 `cd core-rs; cargo test --workspace` 与 `cargo clippy --workspace --all-targets -- -D warnings`。
2. **契约生成与 JVM 核对齐**：
   - 跑 `python tools/codegen/generate_ts_contracts.py` 并更新 `docs/specs/full_surface_registry.json` 与 `docs/specs/api-and-protocol.md`。
   - 同步更新 `ConfigScope`、`AgentConfigScope`、`CoreDtos`、`ConfigRepository`（本机 + 远端）、`SessionRepositoryImpl` + `AgentConfigRows`（Copy-on-Create 完整快照 + `resetConfigToGlobal` 保留 `workspaceId` 并回落工作区默认）、`RuntimeSessionSend`（与 Rust `create_session` 1:1 对齐）、`WorkEnvRoutes`（3 条新路由 + 删除清理）。
3. **安卓端纯平顶栏 + 工作区强耦合 + 稀疏草稿与一键设默认**：
   - 删除 `ChatTopBarScrim` 及 `computeChatTopScrimStops`。
   - 在 `ChatSelection` 新增 `switchWorkspace(workspaceId, sessionId, assistantId)` 与按 `(nodeId, workspaceId)` 隔离的稀疏草稿存储；在 `ChatViewStateStore` 持久化 `lastWorkspaceId`。
   - 改造 `ChatDrawerViewModel`（切换/新建/删除工作区原子切换会话，清理 `runCatching` 吞错/吞取消），删除未使用的 `onNewChatInWorkspace` 死线。
   - 改造 `SessionConfigOwner`、`SessionConfigAccess`、`SessionLocalToolsViewModel`、`SessionConfigScreen` 与 `ChatSendCoordinator`：空白态绝不调用 `updateGlobal`，显示草稿提示与「设为本工作区默认」/「恢复默认」按钮；首发送出稀疏 `draftConfig` + `workspaceId`，收养后清空草稿。
4. **桌面端对齐**：
   - 修复 `createWorkspace` 收口调用 `selectSession(client, null)`；接入 `workspaceConfigs` 与 `draftConfigByWorkspace`；空白态 `updateSessionConfig` 改为写本地草稿，提供 `promoteDraftToWorkspaceDefault` / `resetDraftToWorkspaceDefault`；更新 `SessionConfigModal` / `SessionToolsTab` UI 与提示文案。
5. **原生产物重编、全仓门禁、毒舌复审与真机验证**：
   - 重编 `mio-server-rs.exe` 与 16KB 对齐 Release `libmio_ffi.so`。
   - 跑全套 Rust/JVM/Android/Desktop 单测与 `check_docs_and_contracts.py` / `test_gates.py` / `lineGate` / `architectureBoundaryGate` / `popoverGate`。
   - 派独立 `ruthless-reviewer` 审查全部 diff 直至 `PASS`。
   - 打 Release APK 安装真机 `ZSOVCETOU8RGSO69` 验证纯平顶栏与工作区新建会话隔离，清理全部测试数据。

## Validation and Acceptance
- `python tools/check_docs_and_contracts.py` 退出码 0（5 门全绿，含新路由与 DTO 100% 覆盖）。
- `python tools/test_gates.py` 退出码 0（15/15 PASS）。
- `cd core-rs; cargo test --workspace` 与 `cargo clippy --workspace --all-targets -- -D warnings` 退出码 0，涵盖 7 条先例护栏正反例单测。
- `./gradlew :core:model:test :core:repository:test :core:remote:test :core:runtime:test :feature:chat:testDebugUnitTest :feature:tools:testDebugUnitTest :app:compileDebugKotlin :server:compileKotlin lineGate architectureBoundaryGate popoverGate` 退出码 0。
- `cd desktop; pnpm check; pnpm test; pnpm build` 退出码 0。
- 真机 `ZSOVCETOU8RGSO69` Release APK 截屏核验纯平顶栏无渐隐遮罩 + API/UI 验证 WS1(4工具) → 建 WS2 → 新会话 0 工具泄露。

## Idempotence and Recovery
- 所有工作区默认配置读写均通过幂等 `UPSERT` / `DELETE` 操作既有 `agent_config` 表；历史旧会话读时无损兼容回填，绝不清库。
- 若任一阶段门禁失败，按模块独立回滚或修根因，不跳过不降级门禁。

## Outcomes & Retrospective
- **最终交付结果**：
  - 全栈落地三层工作区配置（`GlobalDefaults → Workspace[W].defaults → Copy-on-Create 27 键物化 Session 独立副本`）、空白新对话稀疏草稿 + 一键「设为工作区默认」/「恢复默认」、模型沿用上次使用模型、工作区–会话强耦合与持久化，以及 Android 纯平透明顶栏（彻底删除 `ChatTopBarScrim`）。
  - 独立 `ruthless-reviewer` 历经 3 轮严审，挖出并彻底闭环 6 个 `[P0]`、8 个 `[P1]`、6 个 `[P2]` 及 1 个二轮新引入的 Android 草稿助手重置状态分叉 `[P1]`，终审签字 **`PASS`**（0 P0 / 0 P1）。
  - 重编最新 Windows Release `mio-server-rs.exe`、16KB 对齐 Release Android `libmio_ffi.so`（13.09 MB，4 个 LOAD 段全 `0x4000`）与 Release APK（`mio-release-20261218-19-53.apk`，21.4 MB，`lintVitalRelease` 0 错误 0 警告）。
  - 真机 `ZSOVCETOU8RGSO69` 实测验收：纯平透明顶栏滚动无渐隐遮罩、嵌入式 Rust FFI 跨工作区零工具串台、Copy-on-Create 快照不被后续工作区修改污染、Class B / `compressRatio: 0` 全返 HTTP 400、探针数据 100% 清理且机主 8 条真实会话与全局配置完好。
- **工程复盘**：
  - 独立清上下文 `ruthless-reviewer` 极高价值：单凭单测很难提前暴露“草稿页双写 `selection.currentAssistantId` 但重置只清草稿”以及“Desktop `getOptionalJson` 失败毒化全局默认”这类跨层隐性状态分叉。
  - `schema_contract_gate.py` 静态锚点由 `get_global_config_defaults_match_mio_model_single_source` 单测锁死，既不改门禁脚本又杜绝了 Rust 双处默认值漂移。
