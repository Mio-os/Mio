# Markdown 解析器升级验证

截至 2026-11-26。当前 `client:renderengine` 已内置官方 0.7.18 发布源码及必要的 Mio 适配。普通 Markdown 仍从 AST 生成原生内容，原生 HTML 仍按完整上下文适配；本次不改列表、完整 Run 气泡或工具展开交互。

## 来源与实际替换

| 对象 | 固定身份 |
|---|---|
| 发布源包 | Maven Central `org.jetbrains:markdown-jvm:0.7.18:sources` |
| 源包 SHA-256 | `b10abb1daf5b2dd3ff1a419afd1713707ba0b5de2bc356a4b3066fa0f880269b` |
| 对应仓库提交 | [`c9d0b18441b9fe27e1eaddcb138b41f17e4be7de`](https://github.com/JetBrains/markdown/tree/c9d0b18441b9fe27e1eaddcb138b41f17e4be7de) |
| 对应依据 | 发布源包 101 个 common Kotlin 与 1 个 JVM Kotlin 文件逐一相同，只忽略换行符 |
| 内置范围 | 101 Kotlin + 3 flex + 1 Ruby；CommonDefs 合并 common/JVM，flex/Ruby 来自对应提交 |

使用发布源码，不依赖发布二进制；不混用 master 或另一个补丁标签。完整上游源码进入内置树，新上游的 StreamingMarkdownFile 等能力随源保留，但现有内容编译器没有切换为该 API。原许可证与上游相同。权威登记见 [NOTICE](../../../client/renderengine/NOTICE.md)，逐文件指纹见[升级清单](../../testcases/markdown-upstream-audit/upgrade-inventory-20261126.json)。

## 必要适配与退役范围

当前与官方 common 源码不同的文件共 12 个，归入六组：

| 适配 | 当前实现 |
|---|---|
| JVM 单平台 | CommonDefs 按发布版 common/JVM 两份文件核对合并 |
| 中文强调 | 两个 delimiter 文件保留中文相邻强调边界；英文和代码字面量有反例断言 |
| 公式单入口 | GFM 默认链不挂 MathParser，保留公共预处理的实际规则与开关语义；不用不同消费面分别复制一套公式解析 |
| HTML 来源 | 五个生成器文件保留可选来源钩子；新上游 Diff 行包装也透传真实代码节点，合成标签不伪造来源 |
| Kotlin 兼容 | 三个生成 Kotlin lexer 使用 lowercase；Java 风格 flex 保持上游原样 |
| lint 兼容 | TopLevelBuilder 的上游缩进实测触发 SuspiciousIndentation，仅保留局部抑制，不改解析行为 |

HTML EOF 和容器约束、表格打断段落与 `removeAt(lastIndex)` 使用上游实现；旧表格补丁、旧 Android pop 补丁和未挂载 MathParser 的旧货币补丁不再保留。后者退役不影响当前真正生效的 MarkdownPreprocess 货币规则。

生成 Kotlin 直接来自已发布源码；本次没有执行 JFlex 再生成，不把模板保真当成生成工具链验收。普通 AST 呈现也不会因来源钩子而回到整篇 Markdown → HTML 的路径。

## 缓存与数据边界

FinalMarkdownCodec 的版本为 3。它同时进入缓存文件键；旧解析结果不再命中，旧版本载荷即使校验正确也不能解码为新产物。新结果从消息原文重建，旧缓存文件仍受原有预算淘汰管理，不清聊天数据库、不改 schema。

两项永久回归分别验证旧版本载荷拒收、同一消息的新旧文件名隔离。进程内缓存随应用进程重建；本次不增加新的缓存层。

## 机器验证

| 范围 | 执行结果 |
|---|---|
| client:contentui 全量 | 121 项，含新增 9 项断言测试 |
| feature:chat 全量 | 582 项，含 31 工具转正文、Home、后台积累和连续性场景 |
| client:editor 全量 | 63 项 |
| 四组历史滚动回放 | 45 项 |
| 原 Home 读位与部分选字探针 | 9 项 |
| 合计 | 820 个不同测试，0 失败、0 错误、0 跳过；新增 9 项已包含在总数内 |
| 编译与门禁 | app:compileDebugKotlin、lineGate、popoverGate、agentBoundaryGate 通过 |
| renderengine:lintDebug | 0 错误、0 警告，3 个上游 TrimLambda 提示 |

首次全量执行的 766 项测试均通过，构建只因上游缩进 lint 失败；确认后保留不改变语义的局部抑制，再完成最终 lint/编译/门禁与额外 54 项回放。不是通过全局禁用 lint 消除错误。

新增 9 项覆盖三个相同异常签名的 HTML EOF 反例、逐字前缀到达、生产编译器继续追加至终稿、中文/英文/代码边界、引用表格列数、公式单入口、Diff 来源和缓存失效。具体用例名、XML 指纹和日志校验见[验证记录](../../testcases/markdown-upstream-audit/upgrade-validation-20261126.json)。

`HtmlPassthroughProbeTest` 的两个方法只是输出观察报告，已计入执行数，但不作为语义正确的证据；HTML 来源等结论来自另外的真实断言。全量结果也不代表像素、GPU 或真实手柄已经验收。测试在保留既有并行修改的工作区执行，这些无关改动不纳入本次升级提交。

### 固定样本对拍

同一记录器对升级后本地产物与官方 0.7.18 二进制执行 27 对样本，均可解析。相对升级前：三个异常消失，其余 24 个样本中 23 个 HTML 不变，引用表格不再多出空单元格。

相对官方二进制仍有六处预期差异：四个中文强调、两项公式单入口策略；来源接口也仍由 Mio 适配提供。不是把 27 次无异常当成全部产品语义通过。原升级前观察保留，当前观察单独记录在[升级后对拍](../../testcases/markdown-upstream-audit/upgrade-observations-20261126.json)，运行方法见[材料入口](../../testcases/markdown-upstream-audit/README.md)。

### 复跑入口

在仓库根执行常规回归与检查：

```powershell
.\gradlew.bat :client:contentui:testDebugUnitTest :feature:chat:testDebugUnitTest :client:editor:testDebugUnitTest :client:renderengine:lintDebug :app:compileDebugKotlin lineGate popoverGate agentBoundaryGate --continue --console=plain
```

历史与原反例采用已存在的入口，不改原输入与断言：

```powershell
.\gradlew.bat -I design/testcases/chat-scroll/replay.init.gradle -I design/testcases/ui-issues/replay.init.gradle :feature:chat:testDebugUnitTest --tests '*HistoryScrollLayoutTest' --tests '*ForegroundFollowLayoutTest' --tests '*HomeReturnBurstTest' --tests '*ToolCompletionEntryReplayTest' --tests '*UiRecheckHomeReadProbeTest' --tests '*UiRecheckSelectionProbeTest' --console=plain
```

本轮另用本机 init 脚本复用独立输出目录并强制执行测试；不以 UP-TO-DATE、NO-SOURCE 或零匹配充当执行。client:renderengine 没有单测源集，解析器的新增断言住在真实消费方 client:contentui，其模块本身以编译、lint 和字节码检查验证。

## 尚未验收的边界

未出包、未装机、未操作或自查 UI。Android API 26 设备未执行；Android 集合兼容目前有源码、生成字节码 `ArrayList.remove(int)` 和 lint 依据。未做新解析器的真机性能对照，不能承诺掉帧已解决。

后续装机由用户验证原暴力输出场景，以及长正文的 HTML/details、公式、31 工具转正文和 Home 返回；预期无同类崩溃，已有内容不闪空、读位按原规则保持。本轮机器结果不能代替该视觉验收。

**生成中正文持续落库仍未实现。** 升级修复已复现的解析器边界，不能让其他致命崩溃或进程终止前的内存内容自动获得持久化；这项缺口单独登记，不以本次通过结果关闭。
