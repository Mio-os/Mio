package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 渲染提交脉冲：正文渲染产物（MarkdownText 的 artifact）**落地提交**那一刻的计数。
 *
 * 存在理由（2026-09-22 底边下垂根治）：气泡高度不由数据（parts）决定，而由 artifact 决定——
 * 解析走 Dispatchers.Default 异步、回灌比 parts 增量晚 1~3 帧。钉底电平若只在 parts 增量时置，
 * 就会被「当时还旧的底」那次测量消费掉：增高落地的那次测量里没有待消费电平 → 底边先往下钻，
 * 直到下一个 chunk 的 Pin 才被顺手拽回（大 chunk 时最后 2~3 行藏进输入框后面）。
 *
 * 本脉冲把点火对齐到**因**（高度即将变化的那一刻）：置电平与 artifact 提交同一拍，增长自己那次
 * 测量里必有待消费电平 = 六版「预布局合流」语义原样复现（该语义即 ChangeLogs 记载的「底边从未
 * 下垂过」的机理）。
 *
 * 与历史两轮事故（per-layout 点火 × 同步强制重测 = 活锁 ANR；死区带 × 反应式同步 Pin = 闪烁）
 * 的结构性区别：**Pin 永远造不出一次渲染提交**——本脉冲只由解析回灌产生，速率受解析与网络钳制，
 * 是纯粹的外因增量，点火环在构造上不存在（不靠带宽/阈值兜，也不靠帧数窗口压）。
 *
 * 写入方 = [MarkdownText] 异步解析回灌处（每次 artifact 落地 +1）；读取方 = [FollowStateObserver]
 * 点火段；经 [LocalRenderCommitTick] 由 [MessageList] 列表级下发（同 [LocalLatexMeasurer] 模式）。
 */
@Stable
internal class RenderCommitTick {
    /** 提交计数：只做「变了没有」的比对，数值本身无意义（snapshotFlow 天然把同帧多次提交合并成一次发射）。 */
    var revision: Int by mutableIntStateOf(0)
        private set

    /** 一次渲染提交（MarkdownText 的 artifact 落地）。 */
    fun tick() {
        revision++
    }
}

/**
 * 列表级下发的渲染提交脉冲（生产者 = 正文渲染层，消费者 = 跟随观察器）。
 * 无 provider 处（如 @Preview 单独渲染气泡）取默认实例：无人观察，写入无副作用。
 */
internal val LocalRenderCommitTick = staticCompositionLocalOf { RenderCommitTick() }