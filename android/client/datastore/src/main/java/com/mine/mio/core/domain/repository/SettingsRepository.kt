package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.CustomFontGroup
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow

// 个性化设置仓库接口，实现在客户端 client:datastore 模块（继承 UserProfileRepository 与 NodeBackgroundRepository 以按节点热切换）
interface SettingsRepository : UserProfileRepository, NodeBackgroundRepository {
    // 主题设置的持久化数据流
    val themeSettings: Flow<ThemeSettings>

    // 首帧用主题快照（同步读落盘镜像，供 Activity 首帧 initialValue）
    fun themeSettingsSnapshot(): ThemeSettings

    // 特效设置的持久化数据流
    val effectSettings: Flow<EffectSettings>

    // 首帧用特效快照（同步读落盘镜像，供聊天页重进首帧 initialValue）
    fun effectSettingsSnapshot(): EffectSettings

    // 偏好开关（渲染/交互/展示/功能）的持久化数据流
    val preferenceSettings: Flow<PreferenceSettings>

    // 首帧用偏好开关快照（同步读落盘镜像，供聊天页重进首帧 initialValue）
    fun preferenceSettingsSnapshot(): PreferenceSettings

    // 用户档案（名称 + 头像 + 设定）的持久化数据流，供设置页用户头与用户资料页消费
    override val userProfile: Flow<UserProfile>

    // 首帧用用户档案快照（同步读落盘镜像，供头像共享元素与聊天页用户头 initialValue）
    override fun userProfileSnapshot(): UserProfile

    // 字体设置（字体组选中 id）的持久化数据流
    val fontSettings: Flow<FontSettings>

    // 首帧用字体快照（同步读落盘镜像，供聊天页首帧 LocalBodyFonts initialValue，避免自定义字体次帧重排闪烁）
    fun fontSettingsSnapshot(): FontSettings = FontSettings()

    // 崩溃常开日志开关的持久化数据流（开启后启动即录 logcat，崩溃自动留档）
    val crashAutoLogEnabled: Flow<Boolean>

    // 聊天背景外观偏好（多图切换 + 动态渐变 + 透明度）
    val chatBackgroundSettings: Flow<ChatBackgroundSettings>
        get() = kotlinx.coroutines.flow.flowOf(ChatBackgroundSettings())

    fun chatBackgroundSettingsSnapshot(): ChatBackgroundSettings = ChatBackgroundSettings()


    // 设置颜色模式
    suspend fun setColorMode(mode: ColorMode)

    // 设置选中的主题 id（预设或自定义）
    suspend fun setThemeId(id: String)

    // 设置动态颜色开关
    suspend fun setDynamicColor(enabled: Boolean)

    // 整体替换自定义主题列表
    suspend fun createCustomTheme(theme: CustomTheme)
    suspend fun updateCustomTheme(theme: CustomTheme): Boolean
    suspend fun deleteCustomTheme(id: String)

    // 设置消息生成周期动态动画开关
    suspend fun setMessageAnimation(enabled: Boolean)

    // 设置全局界面骨相风格 id（切换风格自动载入该风格各自记忆的材质配置）
    suspend fun setStyleKitId(id: String) = Unit

    // 为指定 UI 风格写入单条声明式微调值（即时落盘并同步刷新首帧镜像）
    suspend fun setStyleTuningValue(styleKitId: String, key: String, value: StyleTuningValue) = Unit

    // 将指定 UI 风格的声明式微调恢复为出厂默认（即时落盘并同步刷新首帧镜像）
    suspend fun resetStyleTuning(styleKitId: String) = Unit

    // 为当前 UI 风格选择内置表面材质档位（clean / grain / glass）
    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    suspend fun selectStyleSurfacePreset(presetId: String) = Unit

    // 为当前 UI 风格实时微调并独立保存表面材质参数
    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    suspend fun updateStyleSurface(recipe: SurfacePackRecipe) = Unit

    // 将当前 UI 风格的表面材质恢复为出厂默认
    @Deprecated("Migrating to StylePack tuningByStyleKit in Task A2")
    suspend fun resetStyleSurface() = Unit

    // 设置侧边栏模式（覆盖 Overlay / 挤压 Push）
    suspend fun setSidebarMode(mode: SidebarMode)

    // 滚动回弹开关（默认关 = 硬边界）
    suspend fun setScrollBounce(enabled: Boolean)

    // 消息生成头像涌动开关（生成期间助手头像花边旋转）
    suspend fun setAvatarSurge(enabled: Boolean)

    // 设置 Markdown 渲染开关
    suspend fun setMarkdown(enabled: Boolean)

    // 设置公式 / LaTeX 渲染开关
    suspend fun setLatex(enabled: Boolean)

    // 设置图表 / Mermaid 渲染开关
    suspend fun setMermaid(enabled: Boolean)

    // 设置 HTML 渲染开关（正文白名单，与代码块富渲染各管各的）
    suspend fun setHtml(enabled: Boolean)

    // 设置自动滚动开关
    suspend fun setAutoScroll(enabled: Boolean)

    // 设置发送后用户消息置顶开关（默认关）
    suspend fun setPinUserMessage(enabled: Boolean) = Unit

    // 设置消息生成触觉反馈开关
    suspend fun setHaptic(enabled: Boolean)

    // 设置消息导航按钮开关
    suspend fun setNavButton(enabled: Boolean)

    // 设置「启动时回到原会话」开关（默认开）
    suspend fun setRestoreLastSession(enabled: Boolean)

    // 设置「后台流体云实时通知」开关（默认开）
    suspend fun setLiveUpdateNotification(enabled: Boolean) = Unit

    // 设置显示用户头像开关
    suspend fun setUserAvatar(enabled: Boolean)

    // 设置显示消息气泡开关（用户 + 助手同开同关）
    suspend fun setMessageBubble(enabled: Boolean)

    // 设置「助手头像显示」二选一（助手 / 模型）
    suspend fun setAssistantHeader(display: AssistantHeaderDisplay)

    // 设置显示日期时间开关
    suspend fun setDateTime(enabled: Boolean)

    // 设置显示 Token 统计开关
    suspend fun setTokenStats(enabled: Boolean)

    // 设置记录 HTTP 响应体开关
    suspend fun setHttpBody(enabled: Boolean)

    // 设置用户名称
    override suspend fun setProfileName(name: String)

    // 设置用户头像（私有目录绝对路径，空 = 回落首字符）
    override suspend fun setProfileAvatar(avatar: String)

    // 设置用户设定（{{persona}} 宏数据源，空串 = 未设置）
    override suspend fun setProfilePersona(persona: String)

    // 设置选中的字体组 id
    suspend fun setFontGroupId(id: String)

    // 整体替换自定义字体组列表
    suspend fun setCustomFontGroups(groups: List<CustomFontGroup>)

    // 设置消息正文字号（10~32）
    suspend fun setFontSize(size: Int)

    // 设置消息正文字重（100~900）
    suspend fun setFontWeight(weight: Int)

    // 设置崩溃常开日志开关
    suspend fun setCrashAutoLogEnabled(enabled: Boolean)

    // 聊天背景切换 / 添加 / 移除 / 渐变开关 / 不透明度
    suspend fun setActiveBackground(path: String) = Unit
    suspend fun addBackground(path: String) = Unit
    suspend fun removeBackground(path: String) = Unit
    suspend fun setUseGradientBackground(enabled: Boolean) = Unit
    suspend fun setBackgroundOpacity(opacity: Float) = Unit
    suspend fun setFollowNodeBackground(enabled: Boolean) = Unit

    // 整体替换材质配置（空串 = 清除回内置包现状）
}
