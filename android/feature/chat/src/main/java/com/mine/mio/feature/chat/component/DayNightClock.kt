package com.mine.mio.feature.chat.component

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.styleBlur
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.feature.chat.R
import kotlinx.coroutines.delay

// 昼夜时钟卡尺寸/常量（私有集中）。卡背景透明随主题；间距为用户逐项拍数值，勿动
private val CardPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 8.dp)
private val TrackSidePadding = 8.dp
private val TrackBottomGap = 6.dp         // 轨道 → 底部文字
private val LabelTimeGap = 2.dp           // 底部列：标签 ↔ 时间
private val TimeFontSize = 16.sp
private val TimeLetterSpacing = 0.32.sp   // 0.02em
private val LabelFontSize = 10.sp
private val LabelLetterSpacing = 1.0.sp   // 0.10em
private val GlowBlurRadius = 5.dp        // 时间文字发光模糊（仅深色底启用）
private const val GlowAlpha = 0.55f      // 发光底色 alpha

private const val TickMillis = 15_000L   // 15s tick
private const val LabelSwapMillis = 220  // 底部标签换字淡变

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

// 昼夜时钟卡：渲染当前真实时间所在昼/夜段的进度（滑轨滑块 + 底部两列边界字 + 星星窗口 21:00–05:00，白天无）
// active = 抽屉开启：关闭时冻结 tick 与呼吸动画防空转；schedule 未定位时默认 06:00 / 18:00；点击触发授权或刷新
@Composable
internal fun DayNightClock(
    active: Boolean,
    schedule: DaylightSchedule = DaylightSchedule.Default,
    onClick: (() -> Unit)? = null,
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
    val state = remember(minuteOfDay, schedule) {
        dayNightAt(
            minuteOfDay = minuteOfDay,
            sunriseMinute = schedule.sunriseMinute,
            sunsetMinute = schedule.sunsetMinute,
        )
    }
    DayNightClockCard(
        state = state,
        schedule = schedule,
        nowText = formatHhMm(minuteOfDay),
        active = active,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun DayNightClockCard(
    state: DayNightState,
    schedule: DaylightSchedule,
    nowText: String,
    active: Boolean,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val starColor = MaterialTheme.styleColors.colorScheme.onSurface
    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    Box(
        modifier
            .fillMaxWidth()
            .then(clickModifier)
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
            DayNightLabels(isNight = state.isNight, schedule = schedule)
        }
    }
}

// 底部两列：左 = 当前段起点边界、右 = 将至边界，两端对齐；跨段 220ms 淡变换字
@Composable
private fun DayNightLabels(
    isNight: Boolean,
    schedule: DaylightSchedule,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        BoundaryColumn(leading = true, isNight = isNight, schedule = schedule)
        BoundaryColumn(leading = false, isNight = isNight, schedule = schedule)
    }
}

@Composable
private fun BoundaryColumn(
    leading: Boolean,
    isNight: Boolean,
    schedule: DaylightSchedule,
    modifier: Modifier = Modifier,
) {
    val labelSwapSpec = mioTween<Float>(LabelSwapMillis)
    AnimatedContent(
        targetState = isNight,
        modifier = modifier,
        transitionSpec = { fadeIn(labelSwapSpec) togetherWith fadeOut(labelSwapSpec) },
        label = "boundarySwap",
    ) { night ->
        // 左列显示当前段起点（夜段起点=日落 / 日段起点=日出），右列显示将至边界（反之）
        val startBoundary = if (leading) night else !night
        Column(horizontalAlignment = if (leading) Alignment.Start else Alignment.End) {
            LabelText(stringResource(if (startBoundary) R.string.drawer_clock_sunset else R.string.drawer_clock_sunrise))
            Spacer(Modifier.height(LabelTimeGap))
            GlowTime(formatHhMm(if (startBoundary) schedule.sunsetMinute else schedule.sunriseMinute))
        }
    }
}

@Composable
private fun LabelText(text: String) {
    Text(text = text, style = LabelTextStyle, color = MaterialTheme.textColors.secondary)
}

// 时间字（主题 onSurface）：发光仅深色底保留，发光色取 primary 随主题；同文着色底层 + blur 近似 text-shadow
// （API<31 blur 无效 = 自动退化无发光，不崩）
@Composable
private fun GlowTime(text: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val allowGlow = LocalSurfaceEngine.current.allowsBlur &&
        !LocalReducedMotion.current &&
        MaterialTheme.mioMotion.paradigm != MotionParadigm.Instant &&
        !MaterialTheme.mioShapes.isSharpGeometry
    Box(modifier) {
        if (allowGlow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && scheme.surface.luminance() < 0.5f) {
            Text(
                text = text,
                style = TimeTextStyle,
                color = scheme.primary.copy(alpha = GlowAlpha),
                modifier = Modifier.styleBlur(GlowBlurRadius, BlurredEdgeTreatment.Unbounded),
            )
        }
        Text(text = text, style = TimeTextStyle, color = MaterialTheme.textColors.primary)
    }
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun DayNightClockNightPreview() {
    MioTheme {
        DayNightClockCard(
            state = dayNightAt(22 * 60f + 17f), // 22:17 夜段 + 星星窗口内（默认 06:00/18:00）
            schedule = DaylightSchedule.Default,
            nowText = "22:17",
            active = false,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true, widthDp = 320)
@Composable
private fun DayNightClockDayPreview() {
    MioTheme {
        DayNightClockCard(
            state = dayNightAt(12 * 60f + 10f), // 12:10 日段，无星星（默认 06:00/18:00）
            schedule = DaylightSchedule.Default,
            nowText = "12:10",
            active = false,
            modifier = Modifier.padding(16.dp),
        )
    }
}
