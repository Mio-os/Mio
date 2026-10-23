package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.AssistantHeaderDisplay
import com.mine.minechat.core.model.ChatHeaderStyle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.FontSettings
import com.mine.minechat.core.model.PreferenceSettings
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.Flow

/**
 * 个性化设置仓库（仅定义接口，实现在 data 模块）。
 */
interface SettingsRepository {
    /** 主题设置的持久化数据流（落盘后自动刷新） */
    val themeSettings: Flow<ThemeSettings>

    /** 首帧用主题快照（同步、非 suspend）：读落盘镜像，供 Activity 首帧 initialValue——首帧即真主题零闪变（2026-09-21）。 */
    fun themeSettingsSnapshot(): ThemeSettings

    /** 特效设置的持久化数据流（落盘后自动刷新） */
    val effectSettings: Flow<EffectSettings>

    /**
     * 首帧用特效快照（同步、非 suspend）：读落盘镜像，供聊天页重进首帧 `initialValue`——毛玻璃 /
     * 涌动 / 侧边栏模式不再以默认值起步闪一帧旧态再翻真值（2026-10-14 双击往返重进首帧根治，
     * 见 core:datastore EffectMirror）。
     */
    fun effectSettingsSnapshot(): EffectSettings

    /** 偏好开关（渲染/交互/展示/功能）的持久化数据流 */
    val preferenceSettings: Flow<PreferenceSettings>

    /**
     * 首帧用偏好开关快照（同步、非 suspend）：读落盘镜像，供聊天页重进首帧 `initialValue`——
     * 富路由两门（mermaid / richHtml）不再以默认「关」起步把 html / mermaid 围栏闪成一帧源码卡
     * 再翻快照卡（2026-10-14 双击往返重进路由双判根治，见 core:datastore PreferenceMirror）。
     */
    fun preferenceSettingsSnapshot(): PreferenceSettings

    /** 用户档案（名称 + 头像 + 设定）的持久化数据流，供 home 设置页签顶部用户头、用户消息头部与用户资料页消费 */
    val userProfile: Flow<UserProfile>

    /**
     * 首帧用用户档案快照（同步、非 suspend）：读落盘镜像，供头像共享元素两端与聊天页用户头做
     * `initialValue`。DataStore 异步首读至少晚一帧，而转场飞行体绘制的是**目标端**冷组合的首帧
     * ⇒ 不预填就会飞着兜底首字母（2026-10-09 根因见 core:datastore ProfileMirror）。
     */
    fun userProfileSnapshot(): UserProfile

    /** 字体设置（字体组选中 id）的持久化数据流 */
    val fontSettings: Flow<FontSettings>

    /** 崩溃常开日志开关的持久化数据流（开启后应用启动即自动录制 logcat，崩溃时自动留档） */
    val crashAutoLogEnabled: Flow<Boolean>

    /** 设置颜色模式 */
    suspend fun setColorMode(mode: ColorMode)

    /** 设置选中的主题 id（预设或自定义） */
    suspend fun setThemeId(id: String)

    /** 设置动态颜色开关 */
    suspend fun setDynamicColor(enabled: Boolean)

    /** 整体替换自定义主题列表 */
    suspend fun setCustomThemes(themes: List<CustomTheme>)

    /** 设置消息生成周期动态动画开关 */
    suspend fun setMessageAnimation(enabled: Boolean)

    /** 设置毛玻璃效果开关（全局一闸：消息侧玻璃 + 输入框） */
    suspend fun setGlassBlur(enabled: Boolean)

    /** 设置侧边栏模式（覆盖 Overlay / 挤压 Push） */
    suspend fun setSidebarMode(mode: SidebarMode)

    /** 设置顶栏布局（简洁 Simple = 悬浮底盘圆按钮 / 普通 Normal = 现行顶栏） */
    suspend fun setChatHeaderStyle(style: ChatHeaderStyle)

    /** 写入「消息生成头像涌动」开关（生成期间助手头像花边旋转，默认开） */
    suspend fun setAvatarSurge(enabled: Boolean)

    /** 设置 Markdown 渲染开关 */
    suspend fun setMarkdown(enabled: Boolean)

    /** 设置公式 / LaTeX 渲染开关 */
    suspend fun setLatex(enabled: Boolean)

    /** 设置图表 / Mermaid 渲染开关 */
    suspend fun setMermaid(enabled: Boolean)

    /** 设置 HTML 渲染开关（正文白名单；≠ 代码块 B 类 [setRichHtml]，坑点 #15 两门各管各的） */
    suspend fun setHtml(enabled: Boolean)

    /** 设置代码块 HTML 富渲染开关（B 类快照管线，富内容渲染 T8） */
    suspend fun setRichHtml(enabled: Boolean)

    /** 设置自动滚动开关 */
    suspend fun setAutoScroll(enabled: Boolean)

    /** 设置消息生成触觉反馈开关 */
    suspend fun setHaptic(enabled: Boolean)

    /** 设置消息导航按钮开关 */
    suspend fun setNavButton(enabled: Boolean)

    /** 设置「启动时回到原会话」开关（启动逻辑，默认开；关 = 启动落懒播种新聊天态） */
    suspend fun setRestoreLastSession(enabled: Boolean)

    /** 设置显示用户头像开关 */
    suspend fun setUserAvatar(enabled: Boolean)

    /** 设置显示消息气泡开关（用户 + 助手同开同关） */
    suspend fun setMessageBubble(enabled: Boolean)

    /** 设置「助手头像显示」二选一（助手 / 模型） */
    suspend fun setAssistantHeader(display: AssistantHeaderDisplay)

    /** 设置显示日期时间开关 */
    suspend fun setDateTime(enabled: Boolean)

    /** 设置显示 Token 统计开关 */
    suspend fun setTokenStats(enabled: Boolean)

    /** 设置自动折叠思考开关 */
    suspend fun setFoldThinking(enabled: Boolean)

    /** 设置记录 HTTP 响应体开关 */
    suspend fun setHttpBody(enabled: Boolean)

    /** 设置用户名称（侧边栏底部，点击名称改名） */
    suspend fun setProfileName(name: String)

    /** 设置用户头像（相册选图复制到私有目录后的绝对路径，空 = 回落首字符） */
    suspend fun setProfileAvatar(avatar: String)

    /** 设置用户设定（人设描述，{{persona}} 宏的数据源；空串 = 未设置） */
    suspend fun setProfilePersona(persona: String)

    /** 设置选中的字体组 id（预设或后续自定义） */
    suspend fun setFontGroupId(id: String)

    /** 整体替换自定义字体组列表 */
    suspend fun setCustomFontGroups(groups: List<CustomFontGroup>)

    /** 设置消息正文字号（离散档位，10~32） */
    suspend fun setFontSize(size: Int)

    /** 设置消息正文字重（100~900 整数档位） */
    suspend fun setFontWeight(weight: Int)

    /** 设置崩溃常开日志开关（兜底调试页露出） */
    suspend fun setCrashAutoLogEnabled(enabled: Boolean)
}