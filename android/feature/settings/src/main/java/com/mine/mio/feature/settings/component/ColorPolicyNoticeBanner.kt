package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R
import com.mine.mio.core.designsystem.theme.mioIcons

/**
 * 色彩策略非破坏性提示条：仅当当前风格包的 [ColorPolicy] 为 [ColorPolicy.AccentAndTint] 或
 * [ColorPolicy.Locked] 时展示，告知用户主题配色如何参与渲染，绝不禁用或破坏用户已有配色选择。
 */
@Composable
internal fun ColorPolicyNoticeBanner(
    policy: ColorPolicy,
    modifier: Modifier = Modifier,
) {
    val (tag, messageRes) = when (policy) {
        ColorPolicy.Full -> return
        ColorPolicy.AccentAndTint ->
            "color_policy_banner_accent_and_tint" to R.string.settings_color_policy_accent_and_tint_hint
        ColorPolicy.Locked ->
            "color_policy_banner_locked" to R.string.settings_color_policy_locked_hint
    }
    val engine = LocalSurfaceEngine.current
    val shape = MaterialTheme.mioShapes.container

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(tag)
            .surface(engine.surface(SurfaceSlot.Card, null), shape)
            .clip(shape)
            .padding(horizontal = MaterialTheme.mioSpacing.l, vertical = MaterialTheme.mioSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Info),
            contentDescription = null,
            tint = MaterialTheme.textColors.secondary,
            modifier = Modifier.size(MaterialTheme.mioIcons.smMd),
        )
        Text(
            text = stringResource(messageRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.weight(1f),
        )
    }
}
