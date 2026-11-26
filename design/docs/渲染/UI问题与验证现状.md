# UI 问题与验证现状

截至 2026-11-26。此处对应[77 条历史 UI 表](../../testcases/project-regression/ui-history-source.json)、原方案 D01–D08/B01–B06/G01–G05 和 T01–T22，记录当前自有内容公共层与聊天宿主的验证边界；历史结果与双方原方案保持原样。

按现象查特征、触发条件、原因与处理方式，见[UI 常见问题清单](UI常见问题清单.md)；该资料库保留原 77 场景并补充历史机制，当前验证状态仍以本文为准。

**U26–U28 已于 2026-11-26 修复并通过机器回归，整体 UI 清单真机体验仍待人工验收。** 隔离定向检查 10/10 全部通过（原 5 项失败用例转绿）；`core:contentui` + `feature:chat` 常规单测（含新增永久回归）、`:app:compileDebugKotlin` 与 `lineGate` 均通过（本次不出包、未装机）。G04（U29）冷页占位观测通过仍不代表稳定性达标。

## U26–U28 修复与定向复验结果

| 台账 | 根因与修复 | 验证结果 |
|---|---|---|
| U26 | [DepartureRead.resolve](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/component/HomeChatWindow.kt) 此前只放行相等 part 或 `Text` 前缀追加；现补齐 `preservedBy` 判据，识别 `Thinking` 前缀追加、运行中 `Tool` 演进/完成、`A2ui` 前缀追加与同源 `WebSearch`，改写/替换仍回退邻居 | 定向 2 项转绿；`HomeChatWindowTest` 新增永久回归通过（8/8） |
| U27 | [MessageListScrollEffects](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/MessageListScrollEffects.kt) 离场回调此前在同 `anchorId` 下无条件覆盖为旧 `restoredPosition`；现改为优先采用实时捕获到的 `read.block`，仅当 `read.block == null` 且仍位于原恢复切片行（`row.slice.restore != null`）时回退 `restoredPosition` | 定向 1 项转绿；`HomeProcessRecoveryLayoutTest` 新增永久回归通过（5/5） |
| U28 | [MarkdownMath.kt](../../../core/contentui/src/main/java/com/mine/mio/core/contentui/render/MarkdownMath.kt) 的 `appendInlineContent` 补传 `alternateText = "\$$latex\$"` 替代默认 `U+FFFD`；[MathBlock.kt](../../../core/contentui/src/main/java/com/mine/mio/core/contentui/render/MathBlock.kt) 叠放 `matchParentSize()` 透明 `BasicText("$$latex$$")` 接入原生 `SelectionContainer` 与 `inlineSelectionText` | 定向 2 项转绿（`Left $a+b$ Right`、`Left\n$$a+b$$\nRight`）；`MessageSelectionBoundaryTest` 新增永久回归通过（6/6）；系统手柄与剪贴板仍待真机验收 |

U26 的两项使用原三链审查的同一输入和断言；U27 在断言前先确认真实首可见行是 4、偏移为 13px、实时捕获的块确为 4，排除了空布局或未滚到目标的假失败。另两项 Home 正向对照通过：显式阅读意图阻止旧恢复复跟、返回源检查点不会被未来追加移动。

U28 在当前公共解析与原生组件上复验，先确认真实公式节点、段落和未选尾段已存在，再通过 SelectionState 选择部分范围。它证明已组合选区文本缺失；没有操控原生手柄，也没有代用户验收系统剪贴板。当前 [NativeMessageSelection](../../../feature/chat/src/main/java/com/mine/mio/feature/chat/message/NativeMessageSelection.kt) 只为全选替换全文来源，不能据此关闭部分选区问题。

本轮按“再跑一遍”的范围保留失败证据与清单，不修改这些业务实现。

## 已执行的常规机器回归

源码基线为 71e2bba96 加当时的并行工作区，包含未提交的通知、公共组件等改动；结果不冒充该提交的纯净检出结果。对 3,523 个源码、资源和构建文件留有哈希快照。本任务没有改动业务文件；复核期间出现 MainActivity、启动字标和启动主题三处并行变更，其余 3,520 项未变。当前内容/组件测试源码没有变化，应用编译对最新工作区另行复核。新增的隔离复核材料位于 design/testcases，不接入常规测试源集。

| 模块 | 实际测试数 | 失败 / 错误 / 跳过 |
|---|---:|---|
| core:contentui | 112 | 0 / 0 / 0 |
| feature:chat | 560 | 0 / 0 / 0 |
| core:designsystem | 121 | 0 / 0 / 0 |
| core:editor | 63 | 0 / 0 / 0 |
| core:network | 423 | 0 / 0 / 0 |
| core:runtime | 58 | 0 / 0 / 0 |
| core:kernel | 142 | 0 / 0 / 0 |
| core:domain | 778 | 0 / 0 / 0 |
| core:highlight | 25 | 0 / 0 / 0 |
| 合计 | 2,282 | 0 / 0 / 0 |

所有 Test 任务强制重新执行并禁用测试结果缓存，按本轮新生成 XML 计数。应用 Kotlin 编译、lineGate、popoverGate、agentBoundaryGate 通过。core:renderengine 没有独立测试源集，未将其算成通过；相关语义由 contentui/chat 覆盖。未执行 APK 打包或安装。

以下是本轮确实重新执行的重点接线，不以局部模型代替完整页面：

| 检查 | 当前结果与限制 |
|---|---|
| ProcessToBodyFollowLayoutTest：2 项 | 31 条合成普通工具经真实 MessageList 和真实展开回调打开；转正文、完成后超过 600ms 再发生实际宽度/高度重排，跟随与主动滑离对照均通过。没有执行 31 次真实内核/网络工具调用，也没有覆盖每种复杂工具 |
| HomeProcessRecoveryLayoutTest：4 项 | 展开的思考/工具延迟交付、强制淘汰准备缓存后的 Home 首帧几何与读位通过；这不覆盖 U26/U27 的另一类离场捕获条件 |
| StreamFollowSettlingLayoutTest：6 项 | 迟到排版、长静默和收起等现有布局回归通过。边界用例断言真实高度变化，没有只在 600ms 静止采样 |
| HomeAndPageFollowLayoutTest：5 项；HomeReturnLiveSourceLayoutTest：2 项 | 现有后台、分页与 Home 来源接线通过；不等于设备后台保活、息屏网络或进程重建已经验收 |
| StreamingMarkdownCompositionTest：7 项 | 当前主正文缓存、保稿与异步交接回归通过；仍不代表所有 Markdown 结构变化都无目视闪烁 |
| MessageSelectionBoundaryTest：5 项 | 已有正文选择和全文来源回归通过；U28 的两个部分公式反例单独失败，不能合并宣布选择全过 |

## 77 条历史表

新映射：[CSV](../../testcases/ui-issues/history77-results.csv) / [JSON 与逐项证据](../../testcases/ui-issues/history77-results.json)。原 77 条场景、原覆盖分级和旧执行结果均保留，没有覆盖旧轮次的 verification.json。

| 本轮状态 | 历史条数 |
|---|---:|
| 对应本地行为通过；真机未验 | 15 |
| 局部测试通过；历史整项未验 | 51 |
| 局部通过，含已退役测试；历史整项未验 | 1 |
| 原表未定位本地专项 | 10 |

52 条局部覆盖不能提升为“已解决”。第 62 条关联的 ToolResultPagingTest 已随重复分页退出；现存工具图配对测试通过，但旧测试退役不算通过，也不证明图片弹窗首帧稳定。其余原选择规则均有本轮匹配报告，没有用零用例填数。

四类历史测试在当前代码下同轮重新执行：HistoryScrollLayoutTest 21、ForegroundFollowLayoutTest 7、HomeReturnBurstTest 9、ToolCompletionEntryReplayTest 8，共 45/45；不沿用旧“首跑 + 定点复跑”合成结果。只为迁移后的公共磁盘存储更新了两处 import，原输入、同步前提和断言未改。

另外重跑 12 个模块中关联的 122 项：A2UI、自动化、浏览器、Agent、流程引擎/画布、知识、工具、设置、记忆、技能和工作环境。连同前述九模块共 2,449 项通过，不与反例的重复确认次数累加。仍有 10 条无本地专项，真实 IME、材质、GPU、读屏、系统保活等范围按原表与下表保留未验。

旧 UI-D“再次追加后的 22px 残差”对应场景本次通过，仍不能宣布旧现象的根因已解释；WakeLock 超长续租没有设备行为验证。

## 原 D/B/G 问题汇总的当前状态

“回归通过”只适用于列明的机器路径；“未验”不计为通过。

| 原编号 | 当前状态 |
|---|---|
| D01 普通 Markdown 全篇重解析 | 已有 AST 安全前缀/活动尾部生产路径，增量与冷编译对拍通过；长活动尾段的累计成本和设备长尾耗时未验，不承诺所有输入线性 |
| D02 表格/长列表测量 | 表格与文档回归通过；双阶段测量和块内巨项成本尚未由真机帧数据裁定 |
| D03 中间版本挤占缓存 | 有界缓存仍在；本轮没有缓存命中率/逐出压力专项，不关闭此风险 |
| D04 JSON 双重分页 | 当前工具预览/完整来源回归通过，外层重复分页已退出 |
| D05 大串进入 SavedState | 当前正文不存入工具 SavedState；小型恢复几何和换工具对照通过，未做真实进程 Bundle 极限压测 |
| D06 流式语法成型重排 | 增量语义、半标签/公式/引用回溯回归通过；表格、列表等成型的目视体验未验 |
| D07 Mermaid 首现多次换面 | 已有富内容回归通过；首次真实快照比例、GPU 与材质体验未验 |
| D08 A2UI 扫描/详情更新成本 | 本轮没有相应输入规模与帧耗时专项，不能宣布解决 |
| B01 页面与运行生命周期 | 现有 runtime/kernel 回归通过；没有进行真实页面导航与系统存活验收 |
| B02 无插件任务保活 | 本轮不改变服务策略，P2 与设备保活条件仍不由 UI 测试签收 |
| B03 进程恢复终态 | 内核恢复相关回归通过；真实杀进程、重启与小状态恢复未验 |
| B04 HTTP 200 后体读取失败 | 当前网络捕获与异常终态回归通过；不为过去的 CANCEL 反推唯一原因 |
| B05 文件异常原因链 | 本轮没有“异常产生→文件落盘→重读原因链”的专门断言，不用应用编译代替验收 |
| B06 失败提醒路由 | 当前工作区路由单测通过，包含并行未提交实现；设备通知权限/后台系统交付未验，不代并行任务签收 |
| G01 公共骨架 Insets | 已有布局回归通过；系统导航方式与真机 IME 交叉组合未验 |
| G02 浮层离场/返回 | AppPopover 前台离场 dismiss 对照通过；真实返回键、焦点与跨窗组合未验 |
| G03 公共语义 | 页签 selectableGroup/Role.Tab/selected、折叠状态语义检查通过；真实读屏与字体缩放未验 |
| G04 只读查看器冷页 | U29：真实组件观测为等待文本可见高度 36px，加载后为 361px（受测试视口裁剪的 bounds）。确认占位并非接近等高；观测通过不是稳定性通过，未测实际跳动幅度或帧耗时 |
| G05 输入异步回显 | 普通编辑/选区回归通过，不包含旧回显与新输入乱序；来源/版本边界仍需可控时序用例，本轮没有宣称复现或修复 |

## T01–T22 覆盖边界

| 场景 | 当前可确认的范围；尚缺什么 |
|---|---|
| T01 短文、纯文/Markdown、突发 | 显现与首帧回归通过；真机首字耗时未验 |
| T02 长段/长列表 | 文档增量与历史窗口回归通过；20KB/200KB 同机帧/GC 对照未验 |
| T03 表格碎包、后期列宽 | 既有表格/文档语义布局回归通过；所有切分边界和视觉漂移矩阵未齐 |
| T04 列表松散化、未闭语法 | 已有增量对拍与容错回归通过；真实屏幕成型体验未验 |
| T05 引用/HTML/公式回溯 | 已有来源映射、HTML 和增量对拍通过；不新增脚注能力 |
| T06 代码预览/全文 | 当前预览、选择文本和完整来源回归通过；数万行设备操作未验 |
| T07 长 JSON | 当前格式化、预览、冷准备与换工具回归通过；保存状态极限压力未验 |
| T08 31 工具转正文 | 两项真实页面接线通过；冷/热缓存、显示脚本、JSON/Diff/图片的全部交叉组合未齐 |
| T09 Mermaid | 资源状态回归通过；首次快照真实尺寸/绘制未验 |
| T10 异步图/公式/详情 | 已有就绪/保稿接线通过；真实解码、GPU 与资源失败交叉组合未齐 |
| T11 历史窗口/冷缓存 | 已有历史与恢复回归通过；更长历史的设备体验未验 |
| T12 用户滚动归因 | 既有输入、主动滑离与展开回归通过；真实手势体感未验 |
| T13 IME/输入区/手柄 | 已有视口与布局回归通过；系统 IME 和手柄 BringIntoView 未验 |
| T14 原位选择 | U28 失败；跨未组合中段的任意部分选择、手柄与系统剪贴板未验 |
| T15 Home | 现有恢复/冷准备通过，但 U26/U27 失败，整体不能签收 |
| T16 后台/息屏 | 已有显示来源与后台接续回归通过；真实息屏/有无插件/系统保活未验 |
| T17 配置/进程重建 | 已有状态与内核恢复单测通过；真实 Activity/进程重建未验 |
| T18 失败发生在不同显示面 | 当前路由与运行相关单测通过；系统通知与页面组合未验 |
| T19 停止/队列/旧回调 | 现有 runtime/kernel 回归通过；不把纯逻辑测试当全部 UI 交错验收 |
| T20 审批/表单/全屏离场 | 本轮未进行真实宿主交互；审批离场策略仍按原产品决策，不自动修改 |
| T21 弹层/返回/键盘 | 已有离场和组件回归通过；物理返回、焦点与遮罩未验 |
| T22 语义/错空加载/读屏 | 公共语义和现有状态回归通过；真实读屏、字体缩放和焦点连续性未验 |

旧 K2 的扁平 ChatRow、ChatLayoutBridge、SharedSurfaceBackdrop 等样本实现已经退出当前方案，不能为“重跑”重新接回。其旧几何周期、共享材质原点和行投影碰撞反例标为不适用；并非通过。旧 Projector 的“显现游标未排空却发布终态”探针也不能原样套用，当前路径仍需对应的显现/编译耦合用例，不能因旧类删除便宣布该语义全部解决。

## 复跑与人工验收

隔离反例和重跑命令见[复核材料](../../testcases/ui-issues/README.md)。原反例不改为“预期错误”的通过断言。常规测试 XML 与定向 XML 分开保存，重复确认不累计用例数。本机日志和原始 XML 位于 .dsh-tmp/ui-recheck-20261126。

依据 [ops §9](../../claude/ops.md)，机器不驱动或检查真实 UI；本轮未出包、未装机。后续用户人工验收入口：

1. 主聊天展开思考与 31 个工具，贴底后转正文并完成；看工具保持展开、正文尾部持续跟随，主动上滑后读位保留。
2. 阅读正在追加的思考或即将完成的工具，进入 Home 再返回；看是否仍在同一回复，记录是否退到上一条消息。
3. 长正文恢复后再滑到另一段，Home 往返；看保存的是刚阅读的段落还是第一次恢复的旧段落。
4. 正文对行内/块公式作部分选字并复制；分别记录公式、前后文和全选结果。
5. 冷开大只读文件、长 Markdown 回屏、首次 Mermaid；记录空白、尺寸替换、跳动发生在哪个交付阶段。
6. 普通后台/息屏返回、输入时旧回显、弹层离场与返回键、字体缩放/读屏分别验收；这些不能由 JVM 全绿替代。
