package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable

/**
 * 表面风格包：整套协调的槽位填充（一族一起换，对标 PresetThemes 的主题包模式）。
 *
 * **槽位清单 = 冻结契约**（现存玻璃面 9 处收口而来，不由想象背书；D7 修订：snackbar 拆双语义槽；
 * 悬浮底栏入族；装箱盒头卡 + 盒子弹窗外壳入族 = 13 槽）：
 * 加槽 = 向后兼容扩张（新表面入族）；改槽语义/删槽 = 所有仓与组件一起翻，禁止。
 * 未来风格族（ColorOS / MIUI X / M3 …）= 新增风格包函数，每槽重新配方，消费组件零改动。
 *
 * 与 themeId（颜色主题）正交：颜色 × 表面两个独立选择，自由搭配。
 */
@Immutable
data class SurfaceStylePack(
    /** 助手正文气泡（surfaceContainerHigh 族） */
    val assistantBubble: SurfaceStyle,
    /** 用户正文气泡（primaryContainer 族） */
    val userBubble: SurfaceStyle,
    /** 输入框气泡壳（surfaceContainerLow 族；键盘态形变由组件持有） */
    val composer: SurfaceStyle,
    /** 思考链卡片 */
    val thinking: SurfaceStyle,
    /** 上下文压缩摘要卡 */
    val summary: SurfaceStyle,
    /** Markdown 代码块（翻面卡） */
    val codeBlock: SurfaceStyle,
    /** Markdown details 折叠卡 */
    val details: SurfaceStyle,
    /** Markdown 图片块（相框） */
    val imageBlock: SurfaceStyle,
    /** 全局提示条·成功（语义绿；恒 MineSolid 配方——玻璃线退出 snackbar 槽，见方案 D7 修订） */
    val snackbarSuccess: SurfaceStyle,
    /** 全局提示条·报错（语义红；恒 MineSolid 配方） */
    val snackbarError: SurfaceStyle,
    /**
     * 悬浮底栏（home 家族底部导航栏，2026-10-19 入族）：`surfaceContainer` **实底**（不做 lerp 调和，
     * 保住「比页面深一档」的分层身份）+ softNoise 颗粒 + 发丝描边。
     * **恒 Grain 配方**——用户拍板：底栏与 + 圆**永不走 haze 玻璃线**（悬浮 = 布局全出血、内容从栏底
     * 滚过，不靠透光采样），两包同配不随 useGlass 翻面。
     */
    val bottomBar: SurfaceStyle,
    /**
     * 装箱盒头卡（消息流内「已收起 N 块」那张卡，`message/parts/FoldedBoxCard.kt`）：
     * 跟随玻璃闸——玻璃开 = 真·毛玻璃采样（与思考卡同面同槽色），关 = 颗粒质感。
     */
    val foldedBox: SurfaceStyle,
    /**
     * 装箱盒**弹窗外壳**：恒 Grain 配方，两包同配不随 [useGlass] 翻面。
     * **铁律：独立窗口（Dialog / Popup / BottomSheet）一律不做 haze 采样**——采样源在主窗口，
     * 跨窗口模糊透出的是「窗后那层背景」而不是「卡身后那层」= 观感错位，且逐帧全价重模糊。
     * 弹窗壳与弹窗内全部内容统一走噪点颗粒贴纸；日后要做弹窗玻璃，须先解决跨窗口采样语义。
     */
    val foldedBoxDialog: SurfaceStyle,
)
