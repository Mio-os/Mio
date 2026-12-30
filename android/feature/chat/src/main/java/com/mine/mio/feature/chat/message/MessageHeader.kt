package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EntityIconBackground
import com.mine.mio.core.designsystem.component.EntityIconStyle
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.theme.style.GlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.backdropHazeFor
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ModelInfo
import dev.chrisbanes.haze.HazeState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// 消息头部头像直径（与助手头像一致 32dp）
private val HeaderAvatarSize = 32.dp
// 头像与名称列间距
private val HeaderAvatarGap = 8.dp
// 模型 logo 在圆形底内的内缩（留白，避免 logo 贴边）
private val ModelLogoInset = 8.dp

// 全消息列表共享的不可变线程安全日期格式化器（动态取系统时区）
private val dateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

// 消息头部行：头像 + 名称 + 时间；助手头像二选一（助手/模型），用户整行随「显示用户头像」开关。
// surging=true 时头像轮廓为旋转花边；createdAt<=0 时不显示时间。
// modelId = 本条消息生成时用的模型（库主键，落库字段）——模型头像/名称按它取，不读页面当前模型。
@Composable
internal fun MessageHeader(
    isUser: Boolean,
    config: MessageDisplayConfig,
    createdAt: Long,
    surging: Boolean = false,
    modelId: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // 用户侧：头像开关关闭则整行不显示；助手侧：始终显示（二选一只换头像内容）
    if (isUser && !config.userAvatar) return

    val timeText = if (config.dateTime && createdAt > 0L) formatDateTime(createdAt) else null
    // 本条模型：命中该消息自己的模型才有「它当时的名字」；未命中（旧数据/已删）回落当前模型文案
    val ownModel = config.modelIndex[modelId]

    if (!isUser) {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistantHeaderAvatar(config = config, surging = surging, ownModel = ownModel)
                HeaderTextColumn(
                    name = when (config.assistantHeader) {
                        AssistantHeaderDisplay.Assistant -> config.assistantName
                        AssistantHeaderDisplay.Model -> ownModel?.displayName ?: config.modelName
                    },
                    timeText = timeText,
                    modifier = Modifier.padding(start = HeaderAvatarGap),
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(HeaderAvatarGap))
                trailing()
            }
        }
    } else {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            HeaderTextColumn(
                name = config.userName,
                timeText = timeText,
                alignEnd = true,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(HeaderAvatarGap))
            HeaderAvatarSurface(
                shape = MaterialTheme.mioShapes.avatar,
                hazeState = config.hazeState,
            ) {
                EntityIcon(
                    name = config.userName.trim().take(1).ifEmpty { "M" },
                    image = config.userAvatarImage.takeIf { it.isNotBlank() },
                    style = entityAvatarStyle(HeaderAvatarSize).copy(
                        background = EntityIconBackground.None,
                    ),
                )
            }
        }
    }
}

// 名称 + 时间的竖排列；alignEnd 为用户侧（文本右对齐）时置 true。
@Composable
private fun HeaderTextColumn(
    name: String,
    timeText: String?,
    alignEnd: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        Text(
            text = name.ifBlank { " " },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (timeText != null) {
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// 头像通用表面容器：使用单 Box 轻量 GlassSurface 消费 SurfaceSlot.Pill，
// 零双子节点 Layout 与额外 RenderNode，同时完整吃透背景毛玻璃 / 液态玻璃 / 细颗粒 / 新拟态。
@Composable
private fun HeaderAvatarSurface(
    shape: Shape,
    hazeState: HazeState?,
    surging: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val resolvedHaze = hazeState ?: backdropHazeFor(LocalBackdrop.current)
    val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, resolvedHaze)
    // 涌动花边旋转态由 rotatingAvatarOutline() 裁剪轮廓，移除方形外框与阴影避免边线侵入花边
    val surfaceStyle = if (surging) {
        baseStyle.copy(
            stroke = null,
            rimStroke = null,
            elevation = 0.dp,
            outerShadows = emptyList(),
            innerShadows = emptyList(),
        )
    } else {
        baseStyle
    }
    GlassSurface(
        style = surfaceStyle,
        shape = shape,
        hazeState = resolvedHaze,
        contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        isolateBackdropLayer = false,
        modifier = modifier,
        content = content,
    )
}

// 助手消息头部头像：二选一——助手头像或模型品牌 logo；surging 时轮廓随花边旋转涌动。
// ownModel 非空 = 本条消息当时那轮的模型（图标认 wire 名，中文显示名归一化后命不中品牌表）。
@Composable
private fun AssistantHeaderAvatar(
    config: MessageDisplayConfig,
    surging: Boolean,
    ownModel: ModelInfo?,
) {
    // 品牌匹配名：优先本条模型的 wire 名 → 当前模型 wire 名 → 显示名兜底（首字母）
    // 不包 key(surging)：复用同一 EntityIcon 节点切换轮廓与形状，避免生成结束瞬间销毁重载头像/品牌 SVG。
    val iconName = ownModel?.wireId ?: config.modelWireName.ifBlank { config.modelName }
    val effectiveSurging = isAvatarSurgeEnabled(surging)
    val outline = if (effectiveSurging) Modifier.rotatingAvatarOutline() else Modifier
    val shape = if (effectiveSurging) RectangleShape else MaterialTheme.mioShapes.avatar
    HeaderAvatarSurface(
        shape = shape,
        hazeState = config.hazeState,
        surging = effectiveSurging,
        modifier = outline,
    ) {
        when (config.assistantHeader) {
            AssistantHeaderDisplay.Assistant -> EntityIcon(
                name = config.assistantName.trim().take(1).ifEmpty { "A" },
                image = config.assistantAvatarImage.takeIf { it.isNotBlank() },
                style = entityAvatarStyle(HeaderAvatarSize, shape).copy(
                    background = EntityIconBackground.None,
                ),
            )
            AssistantHeaderDisplay.Model -> EntityIcon(
                name = iconName,
                type = BrandIconType.Model,
                style = EntityIconStyle(
                    size = HeaderAvatarSize,
                    contentSize = HeaderAvatarSize - ModelLogoInset,
                    shape = shape,
                    background = EntityIconBackground.None,
                    fallbackColor = MaterialTheme.styleColors.colorScheme.onSurface,
                ),
            )
        }
    }
}

// 毫秒时间戳 → `yyyy-MM-dd HH:mm:ss`（本地时区）。
private fun formatDateTime(timestamp: Long): String =
    dateTimeFormatter.format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))
