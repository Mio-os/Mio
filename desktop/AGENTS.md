# desktop/AGENTS.md — 全平台桌面端规约

> 本目录是 Windows / macOS / Linux 共用桌面壳（Tauri 2 + TypeScript + React 19 + Tailwind 4 + Zustand）。

## 验证命令（改完必跑）

```powershell
cd desktop
pnpm check      # typecheck + 23 条架构门禁（gates）+ vitest 单测
pnpm build      # 生产构建校验
```

## 硬红线

1. **单一总插座**：所有后端请求与 SSE 订阅统一走 `MioBackendClient`（优先连接本地 Sidecar `mio-server-rs`，也支持热切远端节点）；禁止在组件或 store 中裸写 `fetch`。
2. **能力双表分离**：业务模块与工具显隐只听后端 `nodeCapabilities`；外壳本机特性（`isTauri`、`os`、`framelessWindow`、`windowControlsSide`、`desktopPetOverlay`、`sidecarSupported`）只听本机 `shellCapabilities`，禁止混用。
3. **23 条架构门禁（`pnpm gates`，见 `scripts/check-gates.mjs`）**：
   - `designsystem/` 绝对纯净：禁引 `shell`/`store`/`features`/`api`/`shared` 及 `@tauri-apps/*`。
   - `shared/` 禁反向依赖 `shell/` 或 `features/`；`features/<A>` 严禁跨模块引用 `features/<B>`。
   - **资源统一总出口**：外部模块一律从 `@/designsystem` 与 `@/shared` 总出口导入（禁穿透子路径）；静态资源路径走 `assetRegistry`；字体/渐变/层级/色板全部归口 `designsystem/theme/`。
   - **三层正交外观底座（骨相 × 面料 × 色彩）**：`designsystem/theme/styleKits.ts` 声明纯数据骨相（外壳变体、圆角/动效刻度与 9 槽 `elevation/translucency` 拓扑），`surfaceEngine.ts` 只声明纯光学面料并通过纯函数 `composeSurfacePack` 零特判合成，窗口外壳由 `shell/ShellFrameHost.tsx` 按 `shellVariant` 派发；严禁假抽象、死变量或跨层覆写。
   - **唯一原语派发**：全站按钮、表单、材质槽、浮层菜单项、可选芯片与异步四态统一使用 `<Button>` / `<ButtonLabel>`、`<TextInput>` / `<TextArea>` / `<Select>` / `<Slider>` / `<Checkbox>`、`<Surface>`、`<OptionRow>` / `<OptionSectionHeader>` / `<MenuDivider>` / `<MenuSubHeader>` / `<ChoiceChip>` / `<ListRow>` / `<SectionLabel>` / `<ReadOnlyFieldRow>` / `<CornerCountBadge>` / `<ShimmerBox>` / `<LoadableContent>`，跨页模型与思考档位统一走 `@/shared` 的 `<ModelSelect>` / `<ModelOptionList>` / `<ModelCapsule>` / `<ThinkingLevelSelector>`（全局高亮选择态统一为「高亮文字 + 细描边/对勾」，不套外层 `accent-soft` 底色框；禁止散落旧 `*_CLS` 字符串常量、裸 `.mio-slot-*` 类名或绕过 `ModelSelect` 裸写 `<option>` 枚举模型）。
   - **状态精准订阅**：禁止无 selector 裸调 `useXxxStore()` 全量订阅（统一使用 selector 或 `useShallow`）。
   - 设置与业务模块严禁使用弹窗编辑（`ModalDialog` 仅白名单只读图片灯箱），采用主从双栏 / 就地编辑；设置导航树严格最多 2 级。
   - 禁止硬编码黑白与十六进制色值（统一走 CSS Token）；禁止在 TSX 与非 Token/非风格套件 CSS 规则属性中裸写全局风格槽位对应的字号/圆角/间距/描边/弹层像素与裸安全区（统一走 `kits/<id>.css` + `@theme inline` 语义类、L2 护栏变量与 `--_*` 组件私有变量，受第 23 条门禁 `hardcodedSizeLeaks` 校验）；生产 `.ts`/`.tsx` 与 `.css` 单文件均 ≤ 600 行。
4. **多节点与聊天体验**：
   - 切换或断开节点时必须彻底清空旧节点 SWR 缓存与 SSE 订阅，严禁残留旧节点数据。
   - 聊天列表保持正向布局 + 单消息单列表项（按回合聚合单头像、无框透明时间线折叠过程与独立事件触发卡）+ `use-stick-to-bottom` 防跳与会话读位记忆；空态默认显示「暂无」。
5. **UI 验收**：默认交付代码、`pnpm check` 结果与简明验收清单，不自行操作桌面窗口；仅在用户明确要求时接管实测。
