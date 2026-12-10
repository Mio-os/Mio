# A2UI 实现（Gen-UI 卡片通道）

> 成品实现文档（截至 2026-12-10）。方案与拍板 → `design/功能/A2UI/方案.md`（D1–D9）；任务台账 → 同目录 `待办清单.md`（全局 #86）。
> **架构归属（2026-12-10 迁移）**：原 `core:a2ui` 已彻底从公共无头内核剥离并退役，自研 Kotlin 流分裂器与信封读取器迁入 Android 端 [feature/chat/.../message/parts/a2ui/](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/a2ui/)。公共内核（JVM / Rust）仅透传原始正文文本，Windows/macOS 桌面端直接使用官方 A2UI 1.0 TypeScript SDK；Android 端在聊天展示预处理层按需劈分 `<a2ui-json>` 块，并兼容老库已落盘的 `ChatMessagePart.A2ui`。
> 全局回滚点 = tag `pre-a2ui-migration-20261112`（回退 `git reset --hard pre-a2ui-migration-20261112`）。

## 1. 一句话与链路

模型在正文里吐 `<a2ui-json>[…信封数组…]</a2ui-json>` 哨签块，端侧愈合器截取、androidx.a2ui 渲染器用原生 Compose 画交互卡；与富内容 HTML 通道平行互不干扰。

```
模型 SSE TextDelta
  → 公共无头内核（JVM RoundStreamApplier / Rust mio-agent）：原样保留并落盘 Text（不掺和 A2UI 解析）
  → Android 端 feature:chat 展示预处理层（displayedMessageParts / A2uiColdPreheater）：
      expandA2uiBlocks() → A2uiStreamSplitter（feature:chat/.../a2ui）实时切出 Text + ChatMessagePart.A2ui(raw)
      （老库历史 message_part(type="a2ui") 行原样透传兼容）
  → feature:chat A2uiCard：
      raw → 宿主 A2uiEnvelopeCursor / A2uiPreparation 后台准备 → 已闭合信封、协议对象与完成状态
      → A2uiEnvelopeMapper.parse → A2uiServerToClientMessage
      → A2uiMessageProcessor.processMessage（androidx.a2ui）→ A2uiSurface 原生卡
```

## 2. 关键设计（对应方案 D1–D9）

- **raw 单一真相（D2）**：`ChatMessagePart.A2ui(raw)` 只存标签全文；`closed = raw.endsWith("</a2ui-json>")` 推导，不落库。渲染派生（信封）、历史回传（prompt）、降级显示（源码块）全从 raw 取——零冗余。
- **愈合器归属 Android 表现层（2026-12-10 迁移）**：`A2uiStreamSplitter`（流分裂 + `expandA2uiBlocks`）、`A2uiEnvelopeReader`（规范读取）与 `A2uiEnvelopeCursor`（活动增量读取）位于 `feature/chat/.../message/parts/a2ui/`，仅服务 Android Compose 端；**谷歌出 Kotlin Agent SDK 时整删换同接口 adapter**。
  - 分裂器语义：哨签跨 chunk 劈半续扫（真前缀尾巴扣住不放行）、紧邻 markdown 栅栏双侧剥除（含栅栏自身劈半）、块内只认闭标签。
  - 读取器语义：半截元素丢弃已闭合照收（信封级渐进派生源）；愈合 = 尾逗号 / 字符串裸换行·Tab 按内容收下 / 弯引号拉直两段取优；错误处截停，流式仍可使用已解析的信封，闭标签到达时检查整个 JSON 是否读完；产物 = kotlinx canonical strict JSON（可直接喂渲染器）。
- **流式姿态（D4）**：块开 → 占位行（无已闭合信封时）；信封逐个闭合逐个投喂（fed 游标只喂新到者——createSurface 重复投喂会被拒）；卡片原地长出（animateContentSize 同正文刀路）。流断未闭合、闭合块为空或无法完整解析、信封被拒时，同一卡壳显示简短提示和「查看原文」。展开与收起沿用圆角内的高度动画，展开进入聊天读位。
- **提示词面（D5）**：默认预设内置条目 `genUi`（名「Gen-UI」，默认关）。启用后，用户明确要求卡片时，模型必须输出至少一个完整卡块。Direct JSON 使用 v0.9.1 规范的信封字面量 `"version":"v0.9"` 和 `v0_9` Basic Catalog。每张新卡在同一回复内使用唯一的 `surfaceId`，后续更新沿用该 ID。提示词列出可用组件，排除 Image、Video、AudioPlayer，并提供最小静态卡和提交选择值的表单示例。表单将 `ChoicePicker.value` 和按钮的 `action.event.context` 字段绑定到同一个已初始化的字符串数组路径。BootstrapService 为默认预设补齐或同步条目内容，并保留已有启用位。
- **历史回传**：轮内 = `applier.texts` 原样（含块）；跨轮 = ChatInputMapper `textOf`/`segmentsOf` 把 raw 映回正文——模型看得见自己吐过的卡，跨轮续作不瞎。
- **渲染件（D8）**：androidx.a2ui 1.0.0-alpha02 五工件，仅 feature:chat 消费；compileSdk 37.1（minorApiLevel=1 DSL）在 app + feature:chat 两处，不外溢。**alpha02 API 与 spike 的 alpha01 已断裂**（A2uiMessageParser 变 fun interface、materialA2uiBasicCatalogV1 改 functions 必填、processor 是接口 + compose-ui 顶层工厂函数）——升级时以 javap 对 AAR 验真为准，勿信 androidx-main 源码树（已跑到 alpha02 前面）。
- **信封映射（feature:chat A2uiEnvelopeMapper）**：androidx 的 A2uiJsonMessageParser 需自供 A2uiJsonReader 实现（alpha02 无默认件）——愈合器产物已是规范 JSON，kotlinx 解析直映 `A2uiServerToClientMessage` 更薄；`{"path":…}` 绑定原样保留为 Map 交给渲染器解析。

## 3. 持久化与协议面

- Room：`message_part.type = "a2ui"`，content = raw（自由字面量，无 schema 变更）；护栏 = MessagePartTypeContractTest（7 常量）+ MessagePartTypeCoverageTest（a2ui 样本往返）。
- 内核 wire：`{"type":"a2ui","raw":…}`（KernelWireParts.kt，KernelWire 拆件守 300 硬门）；KernelWireTest 八型往返。

卡片文本框先检查外部规则，再校验非空草稿。进入正则校验时按当前表达式缓存编译结果，规则变化即使用新的表达式。

## 4. M2（2026-11-12 落地）：action 回传 + 跨块编排

- **action 回传链路**：按钮点击 → `A2uiActionInterceptor`（processor 工厂第二参，官方拦截点）在点击现场投 `A2uiActionBus`（进程级单例，提问卡 QuestionBus 同款拓扑——避免回调穿五层渲染树）→ ChatScreen `A2uiActionMount` 消费 → `ChatViewModel.onA2uiAction` → `ChatProgrammaticTurns.submit(EXTERNAL)`——**生成中内核排队，本轮收口后消费**。action → 用户消息文本 `[a2ui-action] {"name":"…","context":{…}}`（可见可追溯；GenUiInstructions 教模型认识该格式）。
- **跨块同 surface**：`A2uiCardHost` 消息级宿主 + `owner` 归属账本（surfaceId→partIndex）：后块 updateComponents/updateDataModel/deleteSurface 可编排前块的面；各卡只画自己块建的面。**宿主生命周期（M2.1 修复）= 进程级寄存表 `A2uiCardHostRegistry`（messageId→host 访问序 LRU 32）**——出屏不销毁、回屏原样复用：双向绑定状态（TextField/勾选/拖动）不回炉 + 回屏首帧即全高（feed 早已完成，零增长零弹跳）；`collectOnce()` 单点收集闸（activeSurfaces 是 StateFlow，无收集者也保住已算好的面）；宿主持 applicationContext（IntentUrlOpener 内部自持 app context，不持 Activity 引用）。regenerate = 新版本行新 messageId ⇒ 新宿主自然重建；滚动离屏再回 = 寄存表现成宿主直接复用。**完成态卡无高度动画**（animateContentSize 只服务流式增长期——回屏重入挂动画 = LazyColumn 锚点被 0→全高弹簧顶出「滑一半弹回」）。
- **知情边界（M2.1）**：Tabs 选中/Modal 开合等官方渲染器组合内部状态、卡内 List 滚动位——宿主常驻也救不了（组合域内部状态），回屏回默认；除非卡片走数据模型绑定。LRU 淘汰后的宿主回屏重建 = 回到模型原值（同修复前可接受降级）。
- **高度帽（M2.2）已撤（M2.3，用户裁定「写多高渲染多高」）**：heightIn 整体删除。List 无限高崩溃的终刀 = **映射层纵向 List → Column 改写**（A2uiEnvelopeMapper：官方 List(vertical) 源码实证 = LazyColumn，children/align 与 Column 同构、direction 剥除——全量平铺、零限高、零崩溃；横向 List 不动）。
- **复制/编辑通道（M2.3）**：`copyableText()` 含 `A2ui.raw`（复制、编辑预填、双路复制全通——显示走卡、原文归用户）；TTS 分家 `speakableText()`（不念 JSON）；`applyEditReceipt` 经分裂器重切编辑文本（含 `<a2ui-json>` 块 → Text + A2ui parts，卡不退化纯文本；文本层首位置整体拼接杀散文重复雷）；**gen-ui 条目内容整形自愈**（产品规范文档口径：过期内容启动即覆盖，enabled 位用户选择不回写）。
- **收集循环生命周期铁律（M2.7 终判）**：`collectMessages` **绝不能挂组合域（LaunchedEffect）**——官方实现 finally 会 `surfaceGroup.clear()` 清空全部面（dispose 契约）；收集循环必须住**宿主自己的进程级 scope**（宿主住寄存表 = 消息级生命周期 = 官方说的 ViewModel 等价物），init 即启动永不随组合死；寄存表 LRU 逐出前 `dispose()`（scope.cancel → 官方清面释放）。M2.1 的「activeSurfaces 是 StateFlow 无收集者也保面」假设已被官方 finally 击破——面只在收集循环存活期间存在。
- **卡壳表面（M2.6 用户裁定 + M2.8 透壳）**：A2UI 卡 = 气泡内嵌内容块，外观与代码块**完全同款**——`A2uiShell` 私有壳走 `SurfaceSlot.CodeBlock` 槽（颗粒/发丝描边/毛玻璃，`MarkdownCodeBlock` 逐字同款）+ `respectMessageSurface()` 门；卡本体/占位行（卡片生成中）/降级源码块三处全吃；**毛玻璃受设置开关控制**（`glassEnabled && hazeState != null` 逐调用点评判，同消息同代码块）。**官方 Card 容器透壳（M2.8）**：官方 Card = 不透明 `surface` 底 + `outline` 内描边（源码实证 `CardDefaults.outlinedCardColors`），会盖死身后的玻璃/颗粒壳——壳内 `colorScheme.copy(surface = Transparent, outline = Transparent)` 包卡内容，壳透出、组件色原样（按钮/chips/文字不碰）；不新增槽位（D17）。
- **宿主账本身份（M2.5 修复 → 2026-12-09 统一按卡序号）**：`fed`/`fedEnvelopes`/`rejected` 与 `owner`（`surfaceId → ordinal`）全部按 **A2ui 卡序号**（消息内第几张卡，`a2uiOrdinals()` 纯函数只数 A2ui 分片）记账，**不得用绝对 `partIndex`**——落库收尾 `finalParts` 丢弃空白 Text 分片会让其后下标前移，而宿主进程级常驻，旧下标账本对新下标查询 ⇒ 从零重投 ⇒ 对已存在 surfaceId 重复 createSurface 被拒 + `owner` 归属错位 ⇒ 回 home/退出重进后卡降级消失。`A2uiCardHost.feed(ordinal, prepared)` 同时供冷启动预热器与组合期 `A2uiSurfaceHost` 复用，天然幂等不串位。
- **冷启动首帧零跳动预热（2026-12-09）**：会话尾段若含已闭合 A2UI 卡片，冷启动进页直接走组合期异步解析 + 异步投喂会导致首帧先出 ~40dp「正在加载卡片」占位条、随后长成全高卡片把底端视口顶跳。现将预热前移至 `ChatPresentationPipeline` 放行首屏前：新增 [A2uiColdPreheater.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/A2uiColdPreheater.kt)（通过无反向依赖回调注入 `ChatPresentationPipeline`），在后台线程预解析 JSON、主线程向 `A2uiCardHostRegistry` 宿主幂等投喂并等待 `processor.activeSurfaces` 就绪（200ms 兜底超时）；[A2uiPreparation.kt](../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/parts/A2uiPreparation.kt) 新增 `peek(raw)` 同步命中接口供 `A2uiCard` 传入 `rememberStablePrepared(syncGet = ...)`，上屏第 0 帧即直出完整卡片高度（零占位条闪烁、零底端跳动）。
- **子组件错误占位（M2.4 已终判）**：官方每子组件 Loading/Error/Success 三态，Error 态渲染 ErrorFallback。「风格槽」错误定罪 = **ChoicePicker 形状**——官方 schema：options 每项 `{"label":…,"value":…}` 两键必填（纯字符串 safeCast 拒）、value 恒字符串数组；根因 = M1 提示词签名含糊（模型照抄错形）。修 = GenUiInstructions 按官方 schema 全量重写（连带修 Button variant/action 必填、Tabs `tabs:[{title,child}]`）+ 示例卡 ChoicePicker 实物教学 + `A2uiEnvelopeMapper.healChoicePicker` 字面愈合（纯字符串 options 升 {label,value}、单字符串 value 包数组；path 绑定不猜）。**教训**：提示词里的组件签名必须逐个对官方 schema 抄，不能抄目录指南简写。
- **插话段重启**（steer 清 parts 重长）：卡内投喂前做**信封前缀对拍**（fed/fedEnvelopes 快照）——新内容不以旧前缀开头 = 段重启 → `resetForRestart()` 删旧面清账本 + `restartEpoch` 纪元 → 全体卡从零重喂（不修则同 surfaceId 重吐被拒 → 假降级）。
- **openUrl 已真开**：默认 `Functions(context)` 内置 `IntentUrlOpener`（ACTION_VIEW + CATEGORY_BROWSABLE 白名单）——M1 即生效，M2 验证收案。
- **Tabs 横向滚动（2026-11-14 M2.9，唯一自研 catalog 组件）**：默认预设卡里 5 个 tab 的标题全被砍成「…」。
  - **病根（官方 alpha02 反汇编实证）**：官方 `MaterialA2uiBasicCatalogV1Tabs.TypedContent` 走**固定** `PrimaryTabRow`（`TabRowKt.TabRowWithSubcomposeImpl`）——把卡片可用宽**等分给每个 tab**；叠加标题 `maxLines=1 + softWrap=false + TextOverflow.Ellipsis`（`MaterialA2uiBasicCatalogV1Tabs.kt:74`）⇒ 窄卡每格只剩 ~45dp ≈ 3 个汉字，其余全成省略号。**卡宽本身没有被写死**（= 气泡可用宽），写死的是「等分 + 单行 + Ellipsis」三件套。
  - **修法**：`A2uiTabs.kt` 自研 `MioA2uiTabs`（实现 `A2uiBasicCatalogV1.Tabs`），经 `basicCatalog(tabs = …)` 注入替换官方件（该注入点本就存在，媒体三桩同款）。只换容器：`PrimaryScrollableTabRow`（每 tab 取**自然宽**、总宽超出即**横向拖动**；`edgePadding = 0` 与卡内正文左缘对齐），标题仍单行但不再被等分挤扁。**纵向语义不动**——面板里的 Text/Column 照旧往下无限延伸。
  - **官方 internal 不可跨模块**（踩坑记录）：`MaterialA2uiDefaults`（LoadingIndicator/ErrorFallback/transitionSpec）与 `a2uiAccessibility` 在 Kotlin 侧是 `internal`，javap 只看得到 public 字节码、编译仍报 `INVISIBLE_REFERENCE`——三态占位/转场/无障碍描述在自研件里自绘（定高转圈 120dp、220ms 淡入淡出、`contentDescription` 拼接 label+description），与官方观感对齐但不共享实现。
  - **`TypedContent` 是 context/扩展接收者签名**（Kotlin 2.2+）：实际形态 `context(scope) fun A2uiComponentScope.TypedContent(tabs, accessibility, modifier)`——覆盖时写成 `override fun A2uiComponentScope.TypedContent(...)`，别按 javap 的普通参数列表抄。
  - **选中态越界兜底**：`rememberSaveable` 保选中下标 + `a2uiTabIndex(raw, size)` 钳制（纯函数，`A2uiTabIndexTest` 4 例）——`updateComponents` 换面让 tabs 变短时不钳 = `tabs[index]` 直接 IndexOutOfBounds（画卡即崩）。
  - **同类问题清单（同一轮反汇编全量扫描，除 Tabs 外均未改）**：`Button` 错误占位文案 Ellipsis+maxLines=1（只在 ErrorFallback，正常 label 默认 Clip）、`ChoicePicker` 单行 chip `Ellipsis + widthIn` 限宽（选项列表本体是 FlowRow 换行，安全）、`Row` 无横向滚动（子项被压窄换行，隐性问题）、横向 `List` 官方 = `LazyRow` 天然可滑。**淘汰条件**：官方把 Tabs 改成可滚动（或 catalog 暴露滚动开关）⇒ 删 `A2uiTabs.kt` + 撤 `basicCatalog` 那一行。


### 生成期准备与大容器

每张卡的游标和已解析协议对象归消息 host，标准 JSON 每个追加字符只扫描一次；只映射新闭合信封，已有协议对象复用。编辑/重启重建相应游标；弯引号与畸形输入保留规范读取器的愈合语义。归属只在创建/删除面或 partIndex 变化时更新，不再对所有旧信封反复 parse。processor 的跨块与生命周期契约保留。

32 项以上的 Start Column 接宿主视口：保留完整实际高度和组件状态，仅摆放/记录可见子项；首次真实尺寸仍需组合测量全部子项，不宣称任意交互卡已完全虚拟化。其他布局沿用官方件，不设置高度帽，也不在无界父容器中嵌套竖向 LazyColumn。

## 5. 未做与边界（M3，见方案档案分期）

- **Express 格式 / 自定义 catalog（designsystem 映射）/ 协议 1.0（双向函数调用）** = M3（触发 = 官方动作）。
- 媒体三渲染器（Image/Video/AudioPlayer）仍为空桩——图/视/音走 Coil/Media3 = 远期。
- 按钮 action 的 context 值是**点击现场解析值**（渲染器解析 `{"path"}` 绑定后的值），不是模型原文字面。

## 6. 验收与走查

- 机器侧全绿：core:a2ui 23 例（分裂器 9 + 读取器 14）+ 触面模块单测 + lineGate 硬门 + assembleDebug。
- **真机走查（归用户）**：① 默认预设 → 开「Gen-UI」条目 → 让模型出一张含 Button/TextField 的卡 → 占位 → 卡片渐进长出；② **点按钮 → 出现 `[a2ui-action]` 用户消息 → 模型接着办**（生成中点 = 排队，收口后消费）；③ 关条目 → 模型不再吐标签、消息流零变化；④ 流式中断或输出格式错误 → 短提示 → 「查看原文」缓慢展开 → 「收起原文」缓收；⑤ 重开会话 → 卡片从库恢复渲染；⑥ **插话打断出卡中的回复再续 → 新卡重建不降级**；⑦ **Tabs 标题带横滑（M2.9）**：出那张 5 tab 的卡 → 标题应完整显示（不再有「…」）→ 手指在标题带上左右拖能滑到最后一个 tab → **面板内容照旧往下长、不跟着横滑** → 横滑与聊天列表纵向滚动不打架。

（M1 版本的 §4/§5 已并入上文 §4/§5。）
