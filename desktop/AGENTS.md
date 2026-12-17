# desktop/AGENTS.md — 全平台桌面端规约

> 本目录是 Windows / macOS / Linux 共用桌面壳（Tauri 2 + TypeScript + React 19 + Tailwind 4 + Zustand）。

## 验证命令（改完必跑）

```powershell
cd desktop
pnpm check                      # typecheck + 21 项架构/AST 复杂度/单源 DTO 反重复门禁 + vitest（含真 Sidecar 契约）
node scripts/dom-a11y-gate.mjs  # 真实 HTML/DOM 结构与无障碍静态审计
pnpm build                      # 生产构建校验
```

## 硬红线

1. **严禁手改自动生成类型**：`src/api/generated/*` 由 `python tools/codegen/generate_ts_contracts.py` 从 Rust `mio-model` 自动生成（`.agents/hooks.json` 物理禁止手工编辑），改契约请只改 Rust 真源后重跑生成。
2. **单一总插座与能力双表分离**：所有后端请求与 SSE 订阅走 `MioBackendClient`（禁组件/store 裸 `fetch`）；业务能力只听 `nodeCapabilities`，本机外壳只听 `shellCapabilities`（Tauri 环境探测统一走 `getShellCapabilities().isTauri`，禁散落 `__TAURI_INTERNALS__`）。
3. **21 项架构、复杂度与单源 DTO 反重复门禁（`desktop/scripts/check-gates.mjs` + `tools/ast-rules/rules/typescript.yml`）**：
   - `designsystem/` 绝对纯净：禁引 `shell`/`store`/`features`/`api`/`shared` 及 `@tauri-apps/*`。
   - `shared/` 禁反向依赖 `shell/` 或 `features/`；`features/<A>` 严禁跨模块引用 `features/<B>`。
   - 外部模块一律从 `@/designsystem` 与 `@/shared` 总出口导入；唯一原语派发（`<Button>` / `<TextInput>` / `<Surface>` 等）；媒体协议判断统一走 `MEDIA_PROTOCOL_SPECS`（禁散落 `=== "COMFYUI"`）。
   - 禁止无 selector 裸调 `useXxxStore()`；设置与业务模块禁弹窗编辑；设置导航树最多 2 级；禁硬编码黑白与十六进制色值；生产 `.ts`/`.tsx`/`.css` ≤ 600 行，控制流嵌套与函数圈复杂度受 TS AST 门禁锁死。
4. **前端 DOM 与无障碍纪律**：隐藏态折叠容器必须配 `invisible` + `aria-hidden` + `inert`；禁止不可达的裸 `<div onClick>` 冒充按钮；纯图标按钮必配 `aria-label` 或 `title`；异步回调必带 `try/catch`。
5. **多节点与聊天体验**：切节点必清空旧 SWR 与 SSE；聊天列表正向 + 整气泡渲染 + `use-stick-to-bottom`；空态默认显示「暂无」。
