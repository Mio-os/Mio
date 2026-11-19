# 待发输入与 ZCode 的四项对齐方案

## 1. 目标与范围

本稿供评审。参照本机 ZCode V4 桌面命令入口与 CLI 运行时（`fec975905`），对照 MineChat 的聊天输入、内核调度、模型请求边界与文件恢复。沿用上次报告的编号。第 1 项“发出时忙、收到时已空闲”已在 `d29a4772` 修复，作为全部改动的回归基线。

## 2. 四项行为对照

### 2.1 第 2 项 · 已排队消息的 ↑

- **MineChat。** 点某条用户待发的 ↑，同一个输入 ID 从普通队列进入立即档。父 run 在步首读取它，可继续发送下一次模型请求。如果第一步还没发请求，立即档也可能进入首请求。[队列上提](../../../core/agent/src/main/java/com/mine/minechat/core/agent/SessionInbox.kt#L116) · [循环领取](../../../core/agent/src/main/java/com/mine/minechat/core/agent/AgentLoop.kt#L77)
- **ZCode。** 对已经排队的那一条点“立即发送”，先预约选中项和下一轮执行权，再中断前台、等待它收完，为选中项开独立新轮。新轮受理后才移除选中项。ZCode 另有针对**新输入**的 `guide`，可在完整工具批结束或普通文本回复落库后，在同一轮继续。忙时普通发送默认排队。[选中项立即发送](../../../../ZCode/apps/zcode-cli/packages/bootstrap/src/zcode-protocol-v4/commands/handlers/queue.ts#L331) · [工具批边界](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/turn-tools.ts#L318) · [文本边界](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/turn-stop.ts#L205)
- **例子。** A 在跑，B、C 已排队，点 C 的 ↑。MineChat 可让 A 的下一步读 C。ZCode 的“立即发送”先结束 A，再由 C 独立开轮。B 保持待发，在原有的自动续跑条件满足时才运行。

### 2.2 第 3 项 · 手动 Stop 与下一条输入

- **MineChat。** Stop 按会话查找当前 run 并挂起会话。普通待发、未交付的轮内引导和子代理回执都受影响。下次人工发信会解除挂起，恢复请求可同时领取等待中的回执，旧普通待发随后自动运行。[停止入口](../../../core/kernel/src/main/java/com/mine/minechat/core/kernel/AgentKernel.kt#L172) · [恢复与回执领取](../../../core/kernel/src/main/java/com/mine/minechat/core/kernel/KernelTurnRouting.kt#L31)
- **ZCode。** Stop 可携带界面看到的执行 ID，目标已经换轮时不再取消。普通待发保留，未消费的 guide 原位转为普通待发。停止收口后有旧待发时，再发新消息可选“保留并发送”或“清空并发送”。选保留只发送新消息，旧队列继续暂停。“继续队列”是单独的动作。聊天 Stop 之后，仍在运行的后台任务可以通过独立通道用有效回执唤起父会话。[精确停止](../../../../ZCode/apps/zcode-cli/packages/bootstrap/src/zcode-protocol-v4/commands/handlers/session-flow.ts#L312) · [保留与清空](../../../../ZCode/apps/zcode-cli/packages/bootstrap/src/zcode-protocol-v4/commands/input-admission.ts#L84) · [后台通知](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/runtime-command-queue.ts#L36)
- **例子。** A 运行中排了 B、C。Stop 后发送 D，选“保留”。ZCode 只执行 D，B、C 等用户点“继续队列”。MineChat 会在 D 后继续 B、C。再单测一个时序：界面针对 A 点 Stop，内核收到时 B 已开跑，按 ZCode 应让 B 继续。

### 2.3 第 4 项 · 父 run 最终失败后是否消费下一条

- **MineChat。** 常规 `FAILED` 会走前轮收口的续跑路径。已有专门保护覆盖“回执已领取、写入还未确认”，此时会挂起，避免同批回执反复写入。[终态与取件](../../../core/kernel/src/main/java/com/mine/minechat/core/kernel/AgentKernel.kt#L266)
- **ZCode。** 普通主轮最终报错且有已接收的未来输入时，保留队列，关闭自动续跑，投影记录暂停原因 `error`。用户点“继续队列”后从队首恢复。错误相位允许直接发新问题，发新问题本身不等于恢复旧队列。模型正在重试、工具返回了模型可以处理的错误，都还没到这个终态。[运行时判定](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/turn.ts#L1073) · [错误投影](../../../../ZCode/apps/zcode-cli/packages/bootstrap/src/zcode-protocol-v4/product-projection.ts#L2834) · [新输入的路由](../../../../ZCode/apps/zcode-cli/packages/bootstrap/src/zcode-protocol-v4/projection-state.ts#L215)
- **例子。** A 因鉴权失败结束时，B、C 已排队。MineChat 会启动 B，若凭据仍无效，随后还会启动 C。ZCode 只有 A 报错，B、C 留在原位。修好凭据再点继续，会依次执行 B、C。
- **MineChat 实测。** 在真实内核的执行器终态回调注入失败。只让 A 失败时，B、C 都启动并完成。让三轮全部失败时，仍然依次启动 A、B、C，共三次失败，最终待发为零。

### 2.4 第 5 项 · 运行进程重启后还交付哪些输入

- **MineChat。** 能从文件读到的旧普通待发、上提和未确认回执会恢复到收件箱。在途 run 标记为 `INTERRUPTED`，恢复动作本身不启动模型。之后的显式发送可能携带旧回执，旧待发也可再次得到执行机会。定时任务来源已有单独清理规则。[内核恢复](../../../core/kernel/src/main/java/com/mine/minechat/core/kernel/AgentKernel.kt#L192) · [文件加载](../../../core/kernel/src/main/java/com/mine/minechat/core/kernel/FileKernelStore.kt#L60)
- **ZCode。** 原运行时已经接收、尚未交付的输入，在恢复时结算为 `discarded / session_resumed`。旧普通待发、guide 和待投递的后台通知失去投递资格。诊断可以查到去向，原先排队的文字不会出现在对话里，也不会提示重发。已进入历史的消息保留。若核实旧进程异常退出时仍有未结束、未通知的子代理，ZCode 会在下一次真实模型请求中补一条任务中断说明。[旧输入结算](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/steering.ts#L1595) · [桌面重启用例](../../../../ZCode/packages/desktop/test/e2e/conversation-session/queue/conversation-session-queued-command-restart.test.ts#L60) · [子任务对账](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/background-notifications.ts#L397) · [中断说明交付](../../../../ZCode/apps/zcode-cli/packages/core/src/runtime/methods/turn-loop.ts#L302)
- **例子。** A 在运行，B 已排队，回执 R 已到但尚未写入历史，进程此时退出。恢复后发 D，MineChat 可能把 R 带入 D 的请求、之后再执行 B。按 ZCode，D 的模型请求中没有旧 B、R。仅切页面、退到后台再返回且运行进程还在时，队列保持原样。
- **MineChat 实测还会重复执行新输入。** 在真实文件存储开始读磁盘前暂停恢复，先为新 A 预约，再收新 B。B 先写入收件箱，恢复时同一个 `(t1, B)` 又被追加一次，执行器实际收到 **A → B → B**。预先在同会话文件中写入一条旧待发，重测时旧记录还会被新快照覆盖。上次 A、B 顺序用例用空存储模拟冷启动，覆盖了发送预约，遗漏了磁盘回读。[实际写盘入口](../../../core/kernel/src/main/java/com/mine/minechat/core/kernel/FileKernelStore.kt#L75) · [恢复时追加](../../../core/agent/src/main/java/com/mine/minechat/core/agent/SessionInbox.kt#L212) · [原测试存储](../../../core/runtime/src/test/java/com/mine/minechat/core/runtime/AgentRuntimeFactoryTest.kt#L240)

## 3. 建议实施顺序

优先关闭已复现的冷启动重复执行窗口。恢复读完旧文件之前，新输入可按接收顺序预约，恢复完成再写入可调度收件箱，只有受理成功才向客户端确认。回归同时检查旧文件没有被提前覆盖。这个修复可以先做，旧待发跨版本的处置政策另在第 4 步实施。

1. **先做 Stop 的队列状态（第 3 项）。** 在内核独立记录“普通待发是否自动取下一条”和暂停原因。Stop 命令带预期 run ID，核对后再取消。在同一把调度锁里按原入队顺序将未交付 guide 转回普通待发。向聊天端提供“继续队列”“保留并发送”“清空并发送”三种明确操作。保留或清空只处置用户确认过的待发项，确认后集合若变动应重新显示实际项。子代理回执走自己的领取和合批路径，移除普通恢复发送顺手领取全部回执的耦合。回执自身的写入失败仍按原 ID 对账。
2. **复用队列状态处理最终失败（第 4 项）。** 在内核发出失败终态、选择下一个 run 之前，将已有普通待发置为错误暂停。保留每条消息的 ID、顺序、正文和附件。点击继续时，空闲立即发队首，忙时等当前轮正常收口。用户单独发新问题可以开轮，只有显式恢复才重新打开旧队列。若失败收口时没有待发，之后到达的新输入可直接开轮。已有模型重试、单工具报错和回执写入失败各走原处理路径。
3. **再做选中项立即发送（第 2 项）。** 建议把队列行的 ↑ 明确为“立即发送”，默认发送继续排队。需要边做边改方向时，给新输入提供单独的“本轮引导”意图。内核以稳定输入 ID 预约选中项和下一轮，等前轮释放执行权再启动，保留正文、附件和用户来源。抢占沿用此前自动续跑状态，重复点击只启动一次。启动前失败释放预约、恢复原位，启动后通过运行记录确认消费，避免重复。手动 Stop 的持队选择只用于手动停止。
4. **最后做冷启动对账（第 5 项）。** 用稳定输入 ID 区分旧进程待发、已经写进历史的输入、恢复过程中刚收到的新输入。先将旧进程未投递的记录结算并保留原因，恢复完成后再按接收顺序处理本进程的新输入。已有稳定消息行用于辨认部分写入的回执，避免删历史或重复投递。旧进程有明确中断事实的子代理，单独生成一次状态说明。沿用现有文件账本与会话消息记录，实施前明确升级时对旧待发文件采用同一政策。

## 4. 验收时序

| 固定触发顺序 | 检查实际 run、模型请求和队列 |
|---|---|
| A 忙，排 B、C，点 C 的“立即发送”，交接期间收到回执 R；重复点击 C | A 结束后第一个新 run 只由 C 启动。C 的 ID 只消费一次。B 和 R 按各自交付条件继续。预约后若启动前失败，C 还在原位。 |
| A 忙，用户用“本轮引导”发 G | 在工具批结束或正常文本落库后，下一次模型请求含 G，run ID 仍为 A。若先手动 Stop，未交付 G 回普通队列。 |
| A 忙，排 B、C，Stop，随后发 D | 分别验保留、清空和继续。保留只跑 D，继续按 B → C，清空后 B、C 均无模型请求。D 在运行时点继续，D 先结束。迟到的 Stop 不取消下一轮。有效迟到回执可以单独唤起，旧用户队列继续暂停。 |
| A 鉴权终局失败，B、C 待发 | A、B、C 中只有 A 发过请求。B、C 的 ID、正文和附件完整，且保持可见。换有效凭据、点继续后各执行一次。另验重试后成功、空队列失败、新发 D、独立回执。 |
| 旧进程有 B、G、未投递 R，另有已入历史的消息；分别切页和结束进程 | 切页保留队列。进程重启后旧 B、G、R 不再触发请求，历史保留，可查询旧输入处置。仅打开会话不会调用模型。分别测试子代理已完成、已通知及实际被中断。 |
| 恢复前已有旧文件，恢复过程中新发 A、B | 用真实文件存储阻塞加载，分别让 B 落在读文件前后。旧项只结算一次，本进程 A、B 各交付一次且顺序正确。 |
| 界面读忙，内核先收口再收到“你好”；或内核先收到再收口 | 两种顺序都只新增一个用户 run。另用三份回执、两条未上提的“你好”回归工具批内交付与收口后分轮顺序。 |

## 5. 用户可见的变化

按此方案实施后，点队列行的 ↑ 会中断当前回复。要在原轮补充指令，可选“本轮引导”。Stop 后的新消息可以独立得到回复。故障期间能留住尚未发送的用户输入，同进程恢复后可继续。进程重启会使旧待发失去投递资格，已有历史保留。这项持久化策略会影响升级时已经排队的输入，实施前应告知用户影响范围。

## 6. 当前阶段

2026-11-20 完成两边源码与 ZCode 测试断言对照。MineChat 重跑 33 项内核回归，通过两组无头实验分别复现连续失败和冷启动重复执行。实验采用可控执行器，不访问真实模型。ZCode 桌面端用例本次按源码核对。以上为待实施方案。

2026-11-20 已修复第 5 项中恢复期间重复执行新输入的问题。按 §2.4 的真实文件存储时序复测，空收件箱执行 A → B，已有普通待发时执行 A → 旧待发 → B。恢复完成前旧文件字节保持一致。跨重启的旧待发仍按 MineChat 现行策略恢复，其余对齐项待实施。
