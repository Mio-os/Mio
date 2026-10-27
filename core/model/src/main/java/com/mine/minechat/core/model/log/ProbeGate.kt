package com.mine.minechat.core.model.log

/**
 * **取证探针全局唯一开关**（2026-10-16 用户令：全仓只此一个闸、默认关）。
 *
 * 与 [MineLog] 同包同科：探针闸是日志汇点的孪生件，且必须让全仓（app 壳 / feature / core）都能读。
 * 旧 `FrameGeometryProbe.GEO_ON` 常量已折叠进本开关——**全仓无第二闸**。
 *
 * ## 接入面（两层，翻这一个开关同时翻转两层）
 * 1. **发射层**（MineLog 汇点侧收口）：`MineChatApp` 装配期按关态静默全部取证标签
 *    （RichRepro / GeoProbe / ThinkProbe / RichPerf）——调用点零改动，logcat 与 mine.log
 *    同步安静（[MineLog.silence] 既有机制）。
 * 2. **直连层**（行内判 [ON]）：绕过 MineLog 的裸 `android.util.Log.d`（工具执行 / latex 失败）
 *    与混在契约标签下的个别取证行（快照反查零候选 / B修复·B几何·B隔离读数）。
 *
 * **机械层探针已退役**（2026-10-18 十八拍结案拆除）：UI 帧滚动几何族整体删除
 * （StreamProbe / ThinkingProbe / ThinkingTimeline / FrameGeometryProbe(+Host/Ime) /
 * FrameJankProbe + 各挂点）；现役测量工具 = RichPerfProbe（P1 正文构建/富内容 cost/mark）、
 * BodyBuildProbe（大段 Text 测量）——二者为 P1/T5 未结案族的现役仪表，内部自闸 [ON]。
 *
 * ## 不在闸管辖内的（**不是探针**，关闸照常落盘）
 * - 契约失败收容（MineLog 本职）：快照读写失败、WebView 渲染进程崩溃、通知投递失败、
 *   RichParse 清洗异常退纯文本、RichFreeze 定格失败、RichConsole JS 错误/警告……
 * - AppNav 哨兵（缩放对判定失效的真回归绊线，2026-10-14 起特意留在闸外）。
 * - **功能性探测量**（生产逻辑，只静默其诊断读数、机制照跑）：
 *   RichVisualGate 视觉就绪探测、B 复量确认轮、`REPAIR_VH_JS` 兜底修复。
 *
 * ## 注意
 * 用 `val`（非 const）避免 ON=false 时编译器把后续代码判 unreachable 的告警噪音；
 * release 构建由 R8 常量传播同样折叠为死分支。翻转 = 改值重编译，无需动任何调用点。
 */
object ProbeGate {

    /** 全局唯一开关。`false` = 探针静默 + 测量工具不起；`true` = 恢复取证。〔默认关；2026-10-18 十八拍流式展开卡顿案结案回落，此前取证期曾开；2026-10-27 详情页 40/80 钳制诊断期再开，当日结案回落〕 */
    val ON: Boolean = false
}
