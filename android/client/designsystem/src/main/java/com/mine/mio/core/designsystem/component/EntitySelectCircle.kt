package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface

// 列表卡左侧 40dp 圆形单选槽（与 EntityCard(selected = ...) 配套）：
// 选中为主色圆底 + 对勾；未选为浅容器圆底 + 细描边 + 图标；loading 显示进度转圈。
@Composable
fun EntitySelectCircle(
    selected: Boolean,
    unselectedIcon: ImageVector,
    contentDescription: String,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val avatarShape = LocalMioStyleKit.current.tokens.shapes.avatar
    val selectSurface = if (selected) {
        SurfaceStyle(fill = SurfaceFill.Solid(scheme.primary))
    } else {
        LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null)
    }
    Box(
        modifier = modifier
            .size(Dimens.entitySelectCircleSize)
            .surface(selectSurface, avatarShape)
            .clip(avatarShape)
            .selectable(
                selected = selected,
                enabled = enabled && !loading,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        when {
            loading -> MioCircularProgressIndicator(
                modifier = Modifier.size(Dimens.entitySelectIconSize),
                strokeWidth = Dimens.entitySelectSpinnerStrokeWidth,
                color = if (selected) scheme.onPrimary else scheme.primary,
            )
            selected -> Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Check),
                contentDescription = null,
                tint = scheme.onPrimary,
                modifier = Modifier.size(Dimens.entitySelectIconSize),
            )
            else -> Icon(
                imageVector = unselectedIcon,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(Dimens.entitySelectIconSize),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun EntitySelectCirclePreview() {
    MioTheme {
        val iconPack = LocalMioIconPack.current
        Row(
            modifier = Modifier.padding(Dimens.spacingM),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            EntitySelectCircle(
                selected = true,
                unselectedIcon = iconPack.resolve(MioIconKey.SettingsServer),
                contentDescription = "已选中",
                onSelect = {},
            )
            EntitySelectCircle(
                selected = false,
                unselectedIcon = iconPack.resolve(MioIconKey.SettingsServer),
                contentDescription = "未选中",
                onSelect = {},
            )
            EntitySelectCircle(
                selected = false,
                unselectedIcon = iconPack.resolve(MioIconKey.HomePets),
                contentDescription = "切换中",
                loading = true,
                onSelect = {},
            )
        }
    }
}
