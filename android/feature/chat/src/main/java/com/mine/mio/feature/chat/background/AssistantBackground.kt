package com.mine.mio.feature.chat.background

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.PageBackdrop
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.NodeBackground
import dev.chrisbanes.haze.HazeState

private val HEX_COLOR_RE = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

private fun parseOptionalHexColor(raw: String): Color? {
    val trimmed = raw.trim()
    if (!HEX_COLOR_RE.matches(trimmed)) return null
    val hex = trimmed.removePrefix("#")
    val argb = if (hex.length == 6) {
        (0xFF000000L or hex.toLong(16)).toInt()
    } else {
        // CSS #RRGGBBAA -> Android ARGB
        val r = hex.substring(0, 2).toInt(16)
        val g = hex.substring(2, 4).toInt(16)
        val b = hex.substring(4, 6).toInt(16)
        val a = hex.substring(6, 8).toInt(16)
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }
    return Color(argb)
}

internal fun hasActiveChatRichBackground(
    settings: ChatBackgroundSettings,
    nodeBackground: NodeBackground,
    isLandscape: Boolean,
    suspendsWallpaper: Boolean,
): Boolean {
    if (suspendsWallpaper) return false
    return if (settings.followNodeBackground) {
        when (nodeBackground.mode) {
            NodeBackground.MODE_GRADIENT -> true
            NodeBackground.MODE_IMAGE -> nodeBackground.resolvedImagePath(isLandscape).isNotBlank()
            else -> false
        }
    } else {
        settings.useGradientBackground || settings.activeBackground.isNotBlank()
    }
}

// 聊天背景层（支持「跟随当前节点云端双槽背景」与「仅本机覆盖含实况照片」）：
// 遵循屏幕横/竖方向自动优先匹配对应云端槽位并互补回退，无背景时回退主题底色。
@Composable
fun ChatBackground(
    settings: ChatBackgroundSettings,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    nodeBackground: NodeBackground = NodeBackground(),
    staticBackdrop: StaticBlurredBackdropState? = null,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val defaultBgColor = MaterialTheme.styleColors.colorScheme.background
    val engine = LocalSurfaceEngine.current
    val suspendWallpaper = engine.suspendsWallpaper
    val suspendedCanvasColor = if (suspendWallpaper) engine.pageCanvasColor() else defaultBgColor
    val hasRichBackground = hasActiveChatRichBackground(
        settings = settings,
        nodeBackground = nodeBackground,
        isLandscape = isLandscape,
        suspendsWallpaper = suspendWallpaper,
    )

    val useGradient: Boolean
    val imagePath: String?
    val opacity: Float
    val baseColor: Color

    if (suspendWallpaper) {
        // 当前材质基底要求同色纯底（如一体压模母板）：非破坏性暂挂自定义壁纸与渐变展示，绝不清空已保存配置
        useGradient = false
        imagePath = null
        opacity = 1f
        baseColor = suspendedCanvasColor
    } else if (settings.followNodeBackground) {
        useGradient = hasRichBackground && nodeBackground.mode == NodeBackground.MODE_GRADIENT
        imagePath = if (hasRichBackground && nodeBackground.mode == NodeBackground.MODE_IMAGE) {
            nodeBackground.resolvedImagePath(isLandscape).takeIf { it.isNotBlank() }
        } else {
            null
        }
        opacity = nodeBackground.imageOpacity.coerceIn(0f, 1f)
        baseColor = if (nodeBackground.mode == NodeBackground.MODE_SOLID) {
            parseOptionalHexColor(nodeBackground.solidColor) ?: defaultBgColor
        } else {
            defaultBgColor
        }
    } else {
        useGradient = hasRichBackground && settings.useGradientBackground
        imagePath = if (hasRichBackground && !settings.useGradientBackground) {
            settings.activeBackground.takeIf { it.isNotBlank() }
        } else {
            null
        }
        opacity = settings.backgroundOpacity
        baseColor = defaultBgColor
    }

    val motionPhotoPath = imagePath?.takeIf { !settings.followNodeBackground && isLocalJpegBackground(it) }
    var liveVideoActive by remember(motionPhotoPath) { mutableStateOf(false) }
    PageBackdrop(
        hazeState = hazeState,
        baseColor = baseColor,
        modifier = modifier,
        gradientContent = if (useGradient) {
            { MeshGradientBackground(Modifier.fillMaxSize()) }
        } else {
            null
        },
        imageModel = imagePath,
        imageOpacity = opacity,
        imageContent = if (motionPhotoPath != null) {
            { cover ->
                MotionPhotoBackground(
                    path = motionPhotoPath,
                    cover = cover,
                    onLiveVideoActive = { liveVideoActive = it },
                )
            }
        } else {
            null
        },
        staticBackdrop = staticBackdrop,
        dynamicVideoActive = liveVideoActive,
    )
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun ChatBackgroundGradientPreview() {
    MioTheme {
        ChatBackground(
            settings = ChatBackgroundSettings(useGradientBackground = true, followNodeBackground = false),
            hazeState = HazeState(),
        )
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun ChatBackgroundNonePreview() {
    MioTheme {
        ChatBackground(
            settings = ChatBackgroundSettings(),
            hazeState = HazeState(),
        )
    }
}
