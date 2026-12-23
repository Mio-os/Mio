# desktop/AGENTS.md — 桌面端与 Web 外壳规约

本目录是 Windows / macOS / Linux 共用桌面端与独立 Web 外壳（Tauri 2 + TypeScript + React 19 + Tailwind 4 + Zustand）。改界面前务必先读 [mio-ui](../.agents/skills/mio-ui/SKILL.md)、[DESIGN.md](../DESIGN.md) 与 [ui-rules.md](../docs/guides/ui-rules.md)。

## 常用命令

```powershell
cd desktop
pnpm check      # 类型检查 + 23 项架构门禁 (check-gates.mjs) + Vitest 单测 + 真 Sidecar 互测
pnpm build      # 生产构建
```

## 核心约束

1. **统一网络入口**：所有后端 HTTP 请求与 SSE 订阅都走 `MioBackendClient`（默认连本地 Sidecar `mio-server-rs`，支持热切远端节点）；组件与 Store 内禁止裸调 `fetch`，`store/` 内本地存储统一走 `safeStorage.ts`。
2. **能力双表分离**：业务页面与工具开关只看节点 `nodeCapabilities`；本机壳特性（`isTauri`、`os`、`framelessWindow`、`windowControlsSide`、`desktopPetOverlay`、`sidecarSupported`）只看 `shellCapabilities`。切换或断开节点时必须清空旧节点的 SWR 缓存与 SSE 订阅。
3. **分层边界（由 `scripts/check-gates.mjs` 自动检查）**：
   - `designsystem/` 不依赖 `shell`、`store`、`features`、`api`、`shared` 或 `@tauri-apps/*`。
   - `shared/` 不反向依赖 `shell/` 或 `features/`；`features/<A>` 不跨模块导入 `features/<B>`。
   - 跨目录导入只走 `@/designsystem` 与 `@/shared` 顶层出口，不穿透内部子路径；静态资源走 `assetRegistry`。
4. **复用现有组件原语与主题令牌**：
   - 优先使用 `@/designsystem` 的 `<Button>`、`<TextInput>`、`<TextArea>`、`<Select>`、`<Slider>`、`<Checkbox>`、`<Surface>`、`<OptionRow>`、`<ChoiceChip>`、`<ListRow>`、`<SectionLabel>`、`<ReadOnlyFieldRow>`、`<ShimmerBox>`、`<LoadableContent>`、`<ImageWithFallback>`，以及 `@/shared` 的 `<ModelSelect>`、`<ModelCapsule>`、`<ThinkingLevelSelector>`。
   - 下拉与单选高亮统一为「主题色文字 + 行尾对勾」，不套外层底色框。
   - 设置与业务编辑采用主从双栏或就地编辑，不用弹窗改表单（`ModalDialog` 仅用于只读灯箱预览）；设置树最多 2 级。
   - 颜色统一走 `var(--mio-*)` 语义变量（禁硬编码十六进制或黑白裸色）；共享尺寸走 `kits/<id>.css` 风格槽位，单组件专属几何走 `--_*` 私有变量。
5. **状态与列表体验**：
   - Store 订阅必须带 selector 或 `useShallow`，禁止无参裸调 `useXxxStore()`。
   - 主聊天列表保持正向布局、单消息单列表项（按回合聚合头像与无框折叠过程行）与 `use-stick-to-bottom` 读位稳定；空态统一显示「暂无」。
   - 单文件行数上限：生产 `.ts` / `.tsx` / `.css` ≤ **600** 行。默认交付代码、`pnpm check` 结果与简明验收清单，不主动接管窗口实测。
