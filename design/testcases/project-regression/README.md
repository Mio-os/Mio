# 项目修复回归交付

本目录记录本轮四类逻辑问题与 UI-A 高度突增修复的验证结果。数字由 [refresh.py](refresh.py) 根据本轮结果刷新；机器回归与人工 UI 验收分别记录，缺少结果时不判通过。

<!-- verification-status:start -->
| 验证组 | 实际用例 / 通过 / 失败 / 跳过 | 本轮状态 |
| --- | --- | --- |
| 标准 quality | 4026 / 4020 / 0 / 6 | 通过 |
| 独立探针（目标 43） | 43 / 43 / 0 / 0 | 通过 |
| 历史用例（目标 45，合成） | 45 / 45 / 0 / 0 | 通过 |

完整 UI 首跑：69 项，66 通过、3 失败；其中历史组 45 项，42 通过、3 失败。原失败和 XML 哈希保留在 `historical_45.first_attempt`。
History 定点复跑：已冻结 21 项，21 通过、0 失败；最终历史 45 项按下述首跑与复跑合成口径记录。

证据刷新：2026-11-25T02:07:07+08:00。记录时 HEAD（含本次未提交源码）：`060c9a8e9`。承接提交：`060c9a8e9`。
机器侧三组验证与 UI-A 增长预算断言已通过；人工 UI 仍未验收。

逐组证据见 [verification.json](verification.json)；UI-A 本轮证据：本轮源头增长预算断言通过；真机未验。
<!-- verification-status:end -->

## 修复范围与协作归属

| 编号 | 本轮实现与验证契约 | 主要回归入口 |
| --- | --- | --- |
| R-A3 | 模型协议明确正常完成后才派发工具；限额、截断、错误与 `response.incomplete` 不执行累积工具，正常无参调用保留。 | `IncompleteToolCallReauditTest`、`ChatStreamTerminalToolTest`、`StreamEndSentinelTest` |
| R-HTTP | HTTP 取消关联覆盖响应正文，读完、关闭或 IO 失败后释放；正常慢正文可继续读取。 | `HttpBodyCancellationReauditTest`、`CancellableHttpTest` |
| R-COMFY | 本地任务查询和状态流只持文件短锁，不等待提交、查询、下载网络请求；维护与恢复仍协调文件替换，重复消费者重新核对任务状态。 | `ComfyImageStatusLockReauditTest`、`ComfyImageStatusConcurrencyTest`、`ComfyImageRecoveryTest` |
| R-PLUGIN | 失败事件由内核携带真实 run ID，排队任务在 `onTurnStart` 前失败也能通知发起插件，并保持其他插件的消息权限隔离。 | `ReauditQueuedPluginFailureTest`、`PluginRunFailureDeliveryTest`、`KernelWireTest` |
| UI-A | 正文在源头分帧交付，首包、大段追加及收尾交接使用实际绘制增长预算；新增上限断言，不再只核对底边位置。通过状态以最终报告为准。 | `StreamBlockEntryLayoutTest`、`LiveTextSourceLayoutTest`、`MarkdownSourcePrefixTest`、`LiveTextDeliveryTest` |

“查看项目定位”并行任务实现 HTTP 正文生命周期和 Comfy 文件锁/恢复协调；本任务保留这些实现并补独立复核。网络终态实现及正式测试由本任务完成，双方约定交并行任务提交；Comfy 并发测试也交该提交承接。插件/kernel 与正文增长由本任务完成。承接提交号记录在 [verification.json](verification.json) 的 `coordination.peer_commit`，只接受本地可解析的真实提交。另一任务的九项审计报告与本目录范围不同，不能把其汇总数字替代本轮标准全项目验证。

实现说明见 [插件宿主 API](../../docs/插件宿主API实现.md)、[公共媒体转换](../../docs/公共媒体转换实现.md)；全局台账与变更记录由主任务统一维护。

## 三组验证口径

标准结果来自 57 个有 JVM 测试报告的模块。`app:baselineprofile`、`core:live2d`、`core:renderengine`、`feature:home` 无 JVM 单测源集，本轮不声称它们有独立单测通过。50 份 Lint 报告含 148 条 Warning、14 条 Hint；未过滤 Error 为 0，现有 baseline 仍过滤 9 条 Error。本轮未清理 baseline。三项工程硬门通过，9 个既有 Screen 行数软提示保留。

1. **标准 quality**：生产仓库的 `qualityCheck`，包括标准单测、Lint 与工程门。统计排除独立注入探针和四类历史测试，避免重复计数；构建退出、门和 Lint 单独记录，单测通过不自动等于 quality 通过。
2. **43 项独立探针**：本轮冻结的 `out/fix-20261125/probes/summary.json`。这组包含原问题与新边界的独立复现，不与标准单测合计成“新增通过数”。旧 QQ 整对象回写模拟已排除；当前生产快速终态用例保留。图片读取夹具按实际媒体仓库依赖适配，原断言含义未改变。
3. **历史 45 项**：`HistoryScrollLayoutTest`、`ForegroundFollowLayoutTest`、`HomeReturnBurstTest`、`ToolCompletionEntryReplayTest`，由 [历史复跑入口](../chat-scroll/replay.init.gradle) 注入。最终口径是完整首跑保留的三类 24 项，加上历史夹具同步后定点复跑的 `HistoryScrollLayoutTest` 21 项；不是一次 45 项全绿。它们映射到 77 条历史问题中的有关场景，不能等同于 77 条全部验收。

完整 UI 首跑冻结在 `out/fix-20261125/ui-target-first/`：69 项中 66 项通过、3 项失败。其中新增正文专项 24 项全部通过，历史组为 45 项中 42 项通过、3 项失败。失败均为 `HistoryScrollLayoutTest` 的 `Follow after next chunk`：

| 首跑失败用例 | 期望底边 | 实得底边 |
| --- | --- | --- |
| `holdAndReleaseWithLargePlainTail` | 1356 px | 1432 px |
| `holdAndReleaseWithPlainTailGrowth` | 1356 px | 1452 px |
| `holdAndReleaseWithLargeMarkdownTail` | 1356 px | 1432 px |

旧夹具按固定 80 帧采样；新的正文按源文渐进交付，此时可能仍在交付前缀。同步调整仅涉及 [HistoryScrollLayoutTest](../chat-scroll/HistoryScrollLayoutTest.kt) 与 [HistorySourceReadiness](../chat-scroll/HistorySourceReadiness.kt)：等到完整源文交付、祖先几何连续 3 帧稳定，再执行原有 1 px 断言。原 80 帧采样保留，复跑 XML 中的 `HISTORY_SOURCE` 同时记录已显示/源文长度及自然/裁剪底边，避免把被裁剪边界当成正文最终高度。是否通过由最终 XML 决定；这三项首跑差值也不等于旧 22 px 线索。

定点复跑只执行 History 的 21 项。冻结后把该报告覆盖进 `ui-target/` 的同名 XML，其余三类历史测试沿用首跑原报告；脚本逐报告核对哈希，确认合成来源。首跑完整 XML、构建日志、退出码和失败清单保留，复跑的构建路径与诊断单列在 `verification.json.groups.historical_45`。生产源码相同的依据是执行协调记录：UI 终稿后仅改历史夹具同步；未保存首跑独立源码哈希，因此不声称已做两次源码哈希对照。当前源码变化的哈希清单仍记录在顶层 `source_manifest`。

[77 项 JSON](ui-history-mapping.json) 与 [CSV](ui-history-mapping.csv) 保留每项场景、期望、覆盖级别、选中用例、报告与缺口。[元数据快照](ui-history-source.json) 仅保存历史场景、覆盖关系和用例选择规则，清理 out 后仍可用于新一轮映射。原覆盖分级为 15 项直接覆盖本地行为、52 项局部覆盖、10 项未定位本地专项；此分级不是通过数量。原 `out/audit-20261125/ui-history-mapping.json/csv` 和原历史表保持不变，旧轮次断言不会被当成本轮通过证据。

## 保留的待确认项

- **UI-D：再次追加后的 22 px 残差**。旧轮次出现过一次，随后同源码独立复跑通过。原因未证实；本轮即使对应测试通过，也只补充新观测，不宣称已找到根因或完成修复。
- **WakeLock 续租**。仅有静态待确认线索，未验证设备超过 12 小时后的实际行为，本轮未修改，不记为已复现故障或已修复。

Compose/Robolectric 断言验证本地状态与布局，不代表手机帧率、真实 IME 时序、后台保活、V8、无障碍或外部服务实测。本轮不驱动、不巡检设备 UI。

## 人工验收清单

| 去哪里与操作 | 观察期望 | 异常反馈 |
| --- | --- | --- |
| 主聊天保持贴底，分别生成长 Markdown、纯文本；覆盖大首包、大段追加和完成信号。 | 正文增长连续，底边稳定，收尾不闪空、不突然整屏长高。 | 内容类型、发生在首包/追加/收尾、录屏时间点。 |
| 长正文生成中向上阅读，展开并收起思考块，再主动下拉到底。 | 正在读的内容不被拉走；恢复跟随后继续增长稳定。 | 展开前是否贴底、手指是否仍接触、异常方向。 |
| 正文增长时按住但不拖动，松手后等待下一次 Markdown 追加。 | 松手恢复正常；记录第二次追加是否留下间隙或向下越界。 | 标明是松手瞬间还是下一包之后；该项继续观察 22 px 线索。 |
| 生成长正文期间返回 Home，再回聊天；覆盖仍在生成与已经结束。 | 原内容保持可见、比例正常，回复不消失后重现。 | 离开时和返回时的生成状态。 |
| 主聊天打开、关闭真实键盘；从历史读位重复一次。 | 不扎进输入栏再弹回，不无故改变当前读位。 | 键盘类型、打开/关闭方向、是否贴底。 |
| 工具执行行已出现后等待工具完成。 | 已入场工具行不闪空一帧，结果在原位置更新。 | 工具名、是否有正文同时到达、录屏时间点。 |

其余历史场景按 CSV 的“历史现象及操作 / 通过标准”人工验收。没有人工反馈的条目保持“真机未验”。

## 刷新结果

在源码根目录执行；脚本只读输入证据并写本目录，不运行 Gradle，不触碰 UI，也不改变历史证据：

```powershell
python design/testcases/project-regression/refresh.py
```

默认读取 `out/fix-20261125/quality/summary.json`、`probes/summary.json` 和 `ui-target/` 下已冻结 XML。quality 与 UI 构建完成后，可传最终输出路径及真实承接提交：

```powershell
python design/testcases/project-regression/refresh.py --quality-summary out/fix-20261125/quality/summary.json --ui-xml-dir out/fix-20261125/ui-target --ui-exit-file out/fix-20261125/ui-history-recheck-exit.txt --ui-log out/fix-20261125/ui-history-recheck.log --peer-commit 060c9a8e98cfcfaee63caa62f26fbfb5554a7d5a
```

构建结果取同一目录的 `quality-exit.txt`、`ui-target-exit.txt` 或相应日志；合成定点复跑时按上例传入 `ui-history-recheck-exit.txt`、`ui-history-recheck.log`。首跑和复跑清单默认取 `ui-target-first/summary.json`、`ui-history-recheck/summary.json`，可分别通过 `--ui-first-summary`、`--ui-recheck-summary` 指定。脚本要求 21 项复跑确已成功，且最终 45 项报告逐一与相应来源一致，才能记录历史组通过。输入缺席或构建尚未完成会形成明确的待验证状态，已有数字不会沿用为新的总体结论。最终事实、来源 SHA-256、逐组计数、失败/跳过与协作提交均保存在 `verification.json`。
