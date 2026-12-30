---
trigger: model_decision
description: 编写、修改或审查 Mio Desktop / Web 客户端（desktop/，Tauri 2 + React 19）界面、状态、层级与 Sidecar 代码时必须遵循的规范。
---

# Mio Desktop / Web 端红线（`desktop/`）

## 模块依赖边界（`cd desktop; pnpm.cmd check` 强校验）
- `src/designsystem/` 不得依赖业务、状态或宿主层，且内部按 `color/`（L1）· `core/`（L2A，零静态色板兜底）· `packs/`（L2B）三层无环拆分并由 `src/bootstrapStyleSystem.ts` 唯一装配（Gate #28 强校验）。
- `src/shared/` 不得反向依赖 `shell/` 或 `features/`。
- `src/features/<A>` 禁止跨模块直接引用 `features/<B>`。
- 后端请求统一走 `MioBackendClient`，禁止在组件里散落裸 `fetch`。

## 层级、视觉解耦与安全渲染
- 所有悬浮条、弹层、模态框的 `z-index` 必须统一使用 `desktop/src/designsystem/core/layers.ts`（`Z_CLASS` / `Z_LAYER`），严禁裸写 `z-20`/`z-50` 魔法值，防止被不透明舞台遮挡或与停靠面板重叠；`backdrop-filter` 必须位于已绘制像素层之上才生效。
- **极端风格不覆写 & 禁 Write-Only Token**：视觉封装助手与弹层遮罩 CSS 在极端风格（0dp 直角、零阴影、零模糊）下不得暗中硬覆写不变量；任何新增 DOM 属性/协议字段（如 `data-*`、转场枚举）必须在下游 CSS 或组件渲染分支中存在可执行消费路径，严禁只写不读空转。
- 未信任内容（如工作区项目技能预览、外部文本）必须纯文本渲染，禁止 `dangerouslySetInnerHTML` 或直接渲染未清洗 HTML。

## 状态投影、构建与 Sidecar 生命周期
- 写操作（信任、撤销、配置变更）必须核验后端返回的真实确认态（如 `res.status?.trusted === true`），严禁在 `res.status == null` 或校验失败时前端脑补 `trusted: true`；中止或超时的初始化流程严禁永久写入完成印记。
- 保活页面（如 `SettingsPage`）须防 `activeWorkspaceId` / `activeNodeId` 过期闭包、防窗口事件与 SSE 叠加触发重复刷新风暴，并在切换工作区/节点时立刻清零旧上下文数据。
- `desktop/vite.config.ts` 与 `desktop/vitest.config.ts` 的 `define` 宏与插件配置必须保持一致；生产裁剪真验必须经 `cd desktop; pnpm.cmd build` 实扫真实 `dist/**/*` 产物。
- Tauri Sidecar 在切换远端节点或未用时及时回收，原子临时文件含 PID + 序号防并发冲突，多实例启动必须防将正常并行实例误判为崩溃循环而误清理数据。
- **V8 热路径与保活 DOM 验证**：流式时间线、长列表与大 Markdown 切片渲染严禁在渲染循环内重复编译正则、触发无界深拷贝或同步强制回流；UI/E2E 操作必须过滤保活隐藏节点，所有用户可见文案遵循 [ux-copy-and-strings.md](ux-copy-and-strings.md)。
