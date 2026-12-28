# 全仓地形测绘表（5 项必填槽位）

将测绘结果写入本次会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_recon.md` 或设计稿侦察节）；确属不适用时写明 `不适用——<一句话原因>`，禁止留空。各端具体硬红线参见 `.agents/rules/{rust-core,android-ui,android-testing,desktop-ui}.md`，此处不复述。

## 1. 真实生产链路 vs 退役死代码
- 逐端写出本次能力在生产环境的**真实执行路径**（Android 嵌入式 `libmio_ffi.so` / Desktop Tauri Sidecar / 独立 `mio-server` / 前端宿主入口）；
- 标出需绕开的历史死路径或退役平行代码，确认不复辟任何旧 `:core:*` 逻辑。

## 2. 全仓调用者与同类旁路清单
- 全仓检索穷举所有**同类能力入口**，逐条核对谁走唯一咽喉、谁走旁路：
  - **Rust**：`runner/tool_exec.rs`、`code_mode_tool.rs`（`code_exec`）、`plugin_host_tools.rs`、`routes/*.rs`、`platforms/android/src/*`（JNI）及同类工具；
  - **客户端**：所有消费该状态/权限/样式的宿主屏、弹窗、浮层、副窗（桌宠/iframe）与保活页。

## 3. 拟复用旧函数与下游消费者实证
- **必须打开源码通读函数体，严禁凭函数名猜行为**，登记所有隐藏假设：
  - 路径/文件函数：软链跟随策略、空根/悬空软链、Windows vs Unix 行为差异；
  - 配置/DB/撤销函数：空字段是否静默回落 `"default"`、`reset_*` 是否误清安全键、是否存在级联副作用；
  - **UI 助手与下游令牌**：样式/投影封装（如 `shapeFor`、悬浮栏 `.copy(elevation=...)`）是否暗中硬覆写极端风格契约；拟新增 DOM 属性/状态令牌在下游渲染器中有哪些真实消费者（杜绝“只写不读”）。

## 4. 跨端契约、存储与实时订阅点
- 受影响的 `docs/specs/` 契约文件（`contracts.json`、`provider_catalog.json`、`sqlite_columns_golden.json`）；
- 相关 SSE 失效作用域及双端订阅方式（核查是否误用冷流丢事件、是否按 `nodeId` 四级隔离）。

## 5. 现有门禁与测试现状盘点
- 已覆盖该模块的静态门禁（`docGate`、`contractGate`、`hygieneGate`、`styleSocketGate`、`dimensGate`、`popoverGate`、`architectureBoundaryGate`、Desktop `check-gates.mjs`）；
- 现有测试中的薄弱环节（mock 测 mock、绕过真宿主、Windows 盲区），交 `plan-spec` 补齐前置测试题。
