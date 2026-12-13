# desktop/AGENTS.md — 全平台桌面端规约

> 本目录是 Windows / macOS / Linux 共用桌面壳（Tauri 2 + TypeScript + React 19 + Tailwind 4 + Zustand）。

## 验证命令（改完必跑）

```powershell
cd desktop
pnpm check      # typecheck + 11 条架构门禁（gates）+ vitest 单测
pnpm build      # 生产构建校验
```

## 硬红线

1. **单一总插座**：所有后端请求与 SSE 订阅统一走 `MioBackendClient`（优先连接本地 Sidecar `mio-server-rs`，也支持热切远端节点）；禁止在组件或 store 中裸写 `fetch`。
2. **能力双表分离**：业务模块与工具显隐只听后端 `nodeCapabilities`；窗口标题栏、系统托盘、桌宠悬浮窗、开机自启等只听本机 `shellCapabilities`，禁止混用。
3. **11 条架构门禁（`pnpm gates`，见 `scripts/check-gates.mjs`）**：
   - `designsystem/` 绝对纯净：禁引 `shell`/`store`/`features`/`api`/`shared` 及 `@tauri-apps/*`。
   - `shared/` 禁反向依赖 `shell/` 或 `features/`。
   - `features/<A>` 严禁跨模块引用 `features/<B>`。
   - 设置与业务模块严禁使用弹窗编辑（`ModalDialog` 仅白名单只读图片灯箱），采用主从双栏 / 就地编辑；设置导航树严格最多 2 级。
   - 禁止硬编码黑白及历史色值（统一走 CSS Token）；单文件生产 `.ts`/`.tsx` ≤ 600 行。
4. **多节点与聊天体验**：
   - 切换或断开节点时必须彻底清空旧节点 SWR 缓存与 SSE 订阅，严禁残留旧节点数据。
   - 聊天列表保持正向布局 + 整气泡渲染 + `use-stick-to-bottom` 防跳与会话读位记忆；空态默认显示「暂无」。
5. **UI 验收**：默认交付代码、`pnpm check` 结果与简明验收清单，不自行操作桌面窗口；仅在用户明确要求时接管实测。
