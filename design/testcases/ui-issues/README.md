# UI 问题定向复核材料

当前结果和未完成项见[UI 问题与验证现状](../../docs/渲染/UI问题与验证现状.md)。这些反例独立保存，不自动进入常规测试源集；其中有要求正确行为的失败断言，不能把整批执行失败当成构建环境故障，也不能放宽预期制造通过。

| 材料 | 用途 |
|---|---|
| chat/UiRecheckHomeReadProbeTest.kt | 原三链审查中的五项 Home 检查；只改类名，保留原断言 |
| chat/UiRecheckSelectionProbeTest.kt | 已组合的行内/块公式部分选字，以及 HTML 关闭时实际显示与全文复制对照 |
| editor/UiRecheckColdPageProbeTest.kt | G04 冷页占位和加载后真实可见高度的观测；通过只证明差异存在，不能签收稳定性 |
| replay.init.gradle | 仅当前 Gradle 进程增加上述测试编译输入，不改项目构建文件 |

在仓库根运行（不会生成 APK 或操作设备 UI）：

```powershell
.\gradlew.bat -I design/testcases/ui-issues/replay.init.gradle :feature:chat:testDebugUnitTest --rerun --tests '*UiRecheck*ProbeTest' :core:editor:testDebugUnitTest --rerun --tests '*UiRecheck*ProbeTest' --continue --console=plain
```

允许沿用本机独立构建输出的 init 脚本，防止与并行 Gradle 争抢产物。需要核对 XML 中实际的 5 + 4 + 1 项，不以 `NO-SOURCE` 或零匹配算通过。

检查只使用 JVM/Robolectric、真实解析/组件/布局及选择状态 API。它们不驱动真机、模拟器、原生选择手柄或系统剪贴板。未验证 GPU、材质、屏幕呈现与主观闪烁。

## 77 条历史表

原始场景与选择规则来自 [ui-history-source.json](../project-regression/ui-history-source.json)，不改写旧轮次结果。四类历史复现沿用 [chat-scroll 入口](../chat-scroll/replay.init.gradle)；其中两处磁盘存储 import 随公共层迁移更新，输入与断言保持不变。

```powershell
.\gradlew.bat -I design/testcases/chat-scroll/replay.init.gradle :feature:chat:testDebugUnitTest --rerun --tests '*HistoryScrollLayoutTest' --tests '*ForegroundFollowLayoutTest' --tests '*HomeReturnBurstTest' --tests '*ToolCompletionEntryReplayTest' --continue --console=plain
```

还需执行元数据中关联到的设置、浏览器、记忆、流程等模块测试，不能只跑这 45 项便宣布覆盖全部。使用本轮冻结 XML 生成新映射：

```powershell
python design/testcases/ui-issues/refresh_history.py --xml-root .dsh-tmp/ui-recheck-20261126/full-xml --xml-root .dsh-tmp/ui-recheck-20261126/history-xml
```

输出为 [JSON](history77-results.json) 和 [CSV](history77-results.csv)。原场景、通过标准和 test_files 留在源元数据；新 JSON 按 ID 关联，报告位置和哈希只存一份，逐项证据引用报告并记录选择规则及计数。缺少测试报告、测试名不匹配、跳过与旧测试退役分别记录。15 条直接覆盖、52 条局部覆盖、10 条未定位专项是原覆盖分级，不能当作通过数量；U26–U28 的新增反例仍需单独看。


## 连续性扩展复核

本轮证据索引：[expanded-20261126.json](expanded-20261126.json)。先独立复核原探针及三组永久回归 29/29，再执行九模块 2,307 项（含原探针 10 项）、历史滚动 45 项与其它 12 模块关联 126 项。全部零失败/错误/跳过；冷页观测不等于稳定性通过。

新增 12 项归入常规测试源集，六个目标套件可直接重跑：

```powershell
.\gradlew.bat :feature:chat:testDebugUnitTest --rerun --tests '*TextLayoutEvidenceTest' --tests '*MarkdownContinuityLayoutTest' --tests '*ProcessToBodyFollowLayoutTest' --tests '*HomeProcessRecoveryLayoutTest' --tests '*BackgroundBubbleResumeTest' --tests '*MessageSelectionBoundaryTest' --console=plain
```

这 34 项包含原有场景，不是 34 个新用例。帧采样关闭自动推进，逐次 advanceTimeByFrame 后等待布局；后台准备仍用有界真实等待确认交付，不假定 Dispatchers.Default 受测试时钟控制。取证检查字符自身矩形与裁剪视口，语义节点存在不算末行已入视口；状态/布局通过不代表像素帧、系统输入或物理手柄通过。范围见[当前验证现状](../../docs/渲染/UI问题与验证现状.md#本轮新增的连续性与场景检查)。

本轮保留原探针、77 条元数据与旧结果。BodyPagingTest 已迁至 core:contentui，按当前报告计数；ToolResultPagingTest 已退役，不以原路径缺失或零匹配算通过。
