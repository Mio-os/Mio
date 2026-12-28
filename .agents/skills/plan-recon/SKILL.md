---
name: plan-recon
description: 在 Mio 敲定技术契约或任务拆解之前，需要全仓测绘既有调用链、同类旁路入口、复用旧函数的隐藏假设与跨端影响面时使用。
---

# Mio 全仓侦察与旁路测绘

**核心原则：先摸清全仓真实地形，再定架构契约。** 翻两三个文件就以为看清了全局，是漏掉旁路工具、踩中旧函数副作用和改错退役模块的头号根源。

本技能**严格只读**——只查证与测绘，绝不修改任何业务代码。

## 何时必须触发

满足以下任一条件时，必须在 `plan-spec` / `plan-tasks` 之前执行本技能：
- 改动波及 >3 个文件，或横跨 `core-rs` / `desktop` / Android 任意两端及以上；
- 改动涉及安全、权限、沙箱、文件系统、配置、技能、记忆、Hooks、MCP、插件桥或 SQLite；
- 准备复用既有底层辅助函数、路径解析器、DB 原语或远端仓库封装。

## 侦察执行方式

- 涉及单端少量文件：在当前会话直接并发读取并检索全仓调用链；
- 涉及 2+ 端或 >10 个文件：用 `invoke_subagent`（`TypeName: "research"`）按端（`core-rs` / Android / Desktop）并行只读测绘，避免单上下文遗漏细节。

## 必须产出的 5 项地形测绘表（必填槽位）

将测绘结果写入本次设计/契约会话 Artifact（或独立侦察节）；确实不适用时显式写 `不适用——<原因>`，禁止静默省略：

### 1. 真实生产链路 vs 退役死代码
- 逐端写出本次能力在生产环境的**真实执行路径**（Android 嵌入式 Rust `libmio_ffi.so` / Desktop Tauri Sidecar / 独立 `mio-server` / 前端调用入口）；
- 显式标出需要绕开的非生产/历史死路径，并确认严禁在 `android/api/*` 或 `android/platform/*` 复辟旧 `:core:*` 通用后端逻辑。

### 2. 全仓调用者与同类旁路清单
- 用全仓检索穷举所有**同类能力入口**，逐条核对谁走了统一入口、谁在走旁路：
  - Rust 内核：`runner/tool_exec.rs`、`code_mode_tool.rs`（`code_exec`）、`plugin_host_tools.rs`（插件桥）、`routes/*.rs`（HTTP 路由）、`platforms/android/src/*`（JNI 桥）、以及同类工具（如 `present_tool.rs`、`device_extra_tools.rs`、`patch_git.rs`、`search*.rs`）；
  - 客户端：所有消费该数据/权限的页面、弹窗、设置页与保活页（如 `ChatPage`、`SkillsSection`、`SessionConfigScreen`、`WorkspaceProjectSkillsGate`）。

### 3. 拟复用旧函数的隐藏假设核查
- **必须打开源码通读函数体，严禁凭函数名或注释猜行为**。对每一个计划复用的辅助函数、状态机或 DB 原语，逐项登记：
  - 路径函数：是否跟随软链？根目录不存在或为悬空软链时怎么处理？Windows 与 Unix 行为是否一致？
  - 配置/DB 函数：空字段（如 `workspaceId == ""`）会不会被静默回落成 `"default"`？`reset_*` 会不会连带擦除安全受限键？
  - 撤销/删除函数：是否存在级联副作用（如撤销 hooks 级联撤销所有项目技能）？

### 4. 跨端契约、存储与实时订阅点
- 列出受影响的 `docs/specs/` 文件（`contracts.json`、`provider_catalog.json`、`sqlite_columns_golden.json`）；
- 列出相关的 SSE 失效作用域（`WORKSPACE` / `SKILLS` / `SESSIONS` / `CONFIG` 等）及 Desktop / Android 现有订阅方式（核查是否用冷流导致切后台/跳转丢事件、是否按 `nodeId` 隔离）。

### 5. 现有门禁与测试现状盘点
- 列出已覆盖该模块的静态门禁（`docGate`、`contractGate`、`hygieneGate`、`styleSocketGate`、`dimensGate`、`popoverGate`、`architectureBoundaryGate`）；
- 列出既有测试文件，标出其中只测 mock、绕过真实入口或仅在 Windows 下成立的盲区，交给 `plan-spec` 补齐前置测试题。

## 交接动作

测绘完成并核对无遗漏后，直接将《地形测绘表》交给下一步 **`plan-spec`**（纯局部低风险改动可直接交给 `plan-tasks`）。

## 红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “我知道这个函数怎么写的，不用点开看” | 凭印象复用旧函数是解引用误删目录、洗白安全键、强绑 `default` 的头号元凶。 |
| “只改 `workenv_files.rs`，其他工具不管” | 同类旁路工具（`present`、`device_adb_shell`、`code_exec`、插件桥）往往共用同一攻击面，必须全量测绘。 |
| “顺手把 Android `platform/workenv` 或 `api/contract` 里也写一份通用逻辑吧” | 先确认该能力是否属于全端共性业务（应单源落在 `core-rs/`），严禁在 Android 端复辟平行后端实现。 |
| “边写代码边看调用链更快” | 写到一半才发现旁路会迫使你打丑陋的临时 `if` 补丁，反而返工十倍。 |
