package com.mine.minechat.feature.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.delay

// ── 昼夜时钟卡尺寸/常量（私有集中，ui-rules §3.7）。2026-09-25 瘦身版：卡背景透明随主题
//（天空渐变已删）→ 圆角/clip 一并删除；间距为用户逐项拍数值，勿动 ────────────────────────
private val CardPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 8.dp)
private val TrackSidePadding = 8.dp       // 2026-09-25 拍板加长轨道：14→8（每侧总边距 16+8=24，滑块贴边不碰抽屉沿）
private val TrackBottomGap = 6.dp         // 轨道 → 底部文字
private val LabelTimeGap = 2.dp           // 底部列：标签 ↔ 时间
private val TimeFontSize = 16.sp
private val TimeLetterSpacing = 0.32.sp   // 0.02em
private val LabelFontSize = 10.sp         // 2026-09-25 用户拍板：日落/日出标签 11→10sp
private val LabelLetterSpacing = 1.0.sp   // 0.10em
private val GlowBlurRadius = 5.dp         // 时间文字发光模糊（仅深色底启用）
private const val GlowAlpha = 0.55f       // 发光底色 alpha（primary 着色，blur 会稀释故加深）

private const val TickMillis = 15_000L    // demo setInterval 15s
private const val LabelSwapMillis = 220   // 底部标签换字淡变（demo .fading 220ms）

private val TimeTextStyle = TextStyle(
    fontSize = TimeFontSize,
    fontWeight = FontWeight.Light,
    letterSpacing = TimeLetterSpacing,
    fontFeatureSettings = "tnum", // 等宽数字：跳分不抖列
)
private val LabelTextStyle = TextStyle(
    fontSize = LabelFontSize,
    fontWeight = FontWeight.Medium,
    letterSpacing = LabelLetterSpacing,
)

/**
 * 昼夜时钟卡（2026-09-24 自 design/demo/time.html 主卡片移植；**2026-09-25 用户拍板瘦身**：
 * 删天空渐变背景——卡片透明、颜色全走主题令牌，跟抽屉底色天然相搭；只保留滑轨滑块、底部
 * 两列边界字与星星（窗口 21:00–05:00，白天无）。**同日二次拍板**：「当前」中列删除，当前
 * 时间改以 8sp 小字挂滑块正下方随行（见 [DayTrack]）。行为不变：渲染当前真实时间所在
 * 昼/夜段的进度。
 *
 * 天空/星星数据与绘制在 [DayNightSky]（drawStars），轨道滑块在 [DayTrack]。
 * [active] = 抽屉开启——ModalNavigationDrawer 关闭时面板保持合成，15s tick 与呼吸动画
 * 必须冻结防空转；重开瞬间 tick 立即刷新，滑块进度跳变走瞬移（见 DayTrack SnapThreshold）。
 */
@Composable
internal fun DayNightClock(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    var minuteOfDay by remember { mutableFloatStateOf(currentMinuteOfDay()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            minuteOfDay = currentMinuteOfDay()
            delay(TickMillis)
        }
    }
    val state = remember(minuteOfDay) { dayNightAt(minuteOfDay) }
    DayNightClockCard(state = state, nowText = formatHhMm(minuteOfDay), active = active, modifier = modifier)
}

@Composable
private fun DayNightClockCard(
    state: DayNightState,
    nowText: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val starColor = MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .fillMaxWidth()
            .drawBehind { drawStars(alpha = state.starAlpha, color = starColor) },
    ) {
        Column(Modifier.padding(CardPadding)) {
            DayTrack(
                progress = state.progress,
                isNight = state.isNight,
                active = active,
                nowText = nowText,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TrackSidePadding),
            )
            Spacer(Modifier.height(TrackBottomGap))
            DayNightLabels(isNight = state.isNight)
        }
    }
}

/** 底部两列（2026-09-25 拍板：「当前」中列已删，当前时间改挂滑块下方随行 8sp 小字）：
 * 左 = 当前段起点边界、右 = 将至边界，两端对齐；跨段 220ms 淡变换字。 */
@Composable
private fun DayNightLabels(
    isNight: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        BoundaryColumn(leading = true, isNight = isNight)
        BoundaryColumn(leading = false, isNight = isNight)
    }
}

@Composable
private fun BoundaryColumn(
    leading: Boolean,
    isNight: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = isNight,
        modifier = modifier,
        transitionSpec = { fadeIn(tween(LabelSwapMillis)) togetherWith fadeOut(tween(LabelSwapMillis)) },
        label = "boundarySwap",
    ) { night ->
        // 左列显示当前段起点（夜段起点=日落 / 日段起点=日出），右列显示将至边界（反之）
        val startBoundary = if (leading) night else !night
        Column(horizontalAlignment = if (leading) Alignment.Start else Alignment.End) {
            LabelText(stringResource(if (startBoundary) R.string.drawer_clock_sunset else R.string.drawer_clock_sunrise))
            Spacer(Modifier.height(LabelTimeGap))
            GlowTime(formatHhMm(if (startBoundary) SUNSET_MINUTE_OF_DAY else SUNRISE_MINUTE_OF_DAY))
        }
    }
}

@Composable
private fun LabelText(text: String) {
    Text(text = text, style = LabelTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 时间字（主题 onSurface）：发光仅深色底保留（2026-09-25 拍板）——浅色底上 blur 光晕显脏；
 * 发光色取 primary 随主题。Compose Text 无 text-shadow，用同文着色底层 + Modifier.blur 近似
 *（API<31 blur 无效 = 自动退化无发光，不崩）。 */
@Composable
private fun GlowTime(text: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier) {
        if (scheme.surface.luminance() < 0.5f) {
            Text(
                text = text,
                style = TimeTextStyle,
                color = scheme.primary.copy(alpha = GlowAlpha),
                modifier = Modifier.blur(GlowBlurRadius, BlurredEdgeTreatment.Unbounded),
            )
        }
        Text(text = text, style = TimeTextStyle, color = scheme.onSurface)
    }
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun DayNightClockNightPreview() {
    MineChatTheme {
        DayNightClockCard(
            state = dayNightAt(22 * 60f + 17f), // 22:17 夜段 + 星星窗口内
            nowText = "22:17",
            active = false,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun DayNightClockDayPreview() {
    MineChatTheme {
        DayNightClockCard(
            state = dayNightAt(12 * 60f + 10f), // 12:10 日段，无星星
            nowText = "12:10",
            active = false,
            modifier = Modifier.padding(16.dp),
        )
    }
}
