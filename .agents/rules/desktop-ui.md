---
trigger: glob
globs: "desktop/**"
description: 编写、修改或审查 Mio Desktop / Web 客户端（desktop/，Tauri 2 + React 19）界面、状态、层级与 Sidecar 代码时必须遵循的规范。
---

# Mio Desktop / Web 端红线（`desktop/`）

## 模块依赖边界（`pnpm check` 强校验）
- `src/designsystem/` 不得依赖业务、状态或宿主层。
- `src/shared/` 不得反向依赖 `shell/` 或 `features/`。
- `src/features/<A>` 禁止跨模块直接引用 `features/<B>`。
- 后端请求统一走 `MioBackendClient`，禁止在组件里散落裸 `fetch`。

## 层级、视觉与安全渲染
- 所有悬浮条、弹层、模态框的 `z-index` 必须统一使用 `desktop/src/designsystem/theme/layers.ts`（`Z_CLASS` / `Z_LAYER`），严禁裸写 `z-20`/`z-50` 魔法值，防止被不透明舞台遮挡或与停靠面板重叠。
- 未信任内容（如工作区项目技能预览、外部文本）必须纯文本渲染，禁止 `dangerouslySetInnerHTML` 或直接渲染未清洗 HTML。

## 状态投影与生命周期
- 写操作（信任、撤销、配置变更）必须核验后端返回的真实确认态（如 `res.status?.trusted === true`），严禁在 `res.status == null` 或校验失败时前端脑补 `trusted: true`。
- 保活页面（如 `SettingsPage`）中须防 `activeWorkspaceId` / `activeNodeId` 过期闭包、防窗口事件与 SSE 叠加触发重复刷新风暴，并在切换工作区/节点时立刻清零旧上下文数据。
- `desktop/vite.config.ts` 与 `desktop/vitest.config.ts` 的 `define` 宏与插件配置必须保持一致；Tauri Sidecar 在切换远端节点或未用时及时回收，原子临时文件含 PID + 序号防并发冲突。
