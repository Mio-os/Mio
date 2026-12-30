package com.mine.mio.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val QuickLinkIconSize = 26.dp

private val HomeBadgeSize = 52.dp
private val HomeSearchHeight = 50.dp

/** Chrome 风格新标签主页：居中图标与标题 + 大圆角胶囊搜索框（轻点唤起原地 Omnibox 编辑）。 */
@Composable
internal fun BrowserBlankTab(onOpenAddress: () -> Unit) {
    val engine = LocalSurfaceEngine.current
    val pageBg = engine.pageCanvasColor()
    val badgeShape = MaterialTheme.mioShapes.avatar
    val pillShape = MaterialTheme.mioShapes.pill
    val iconPack = LocalMioIconPack.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .surface(pageCanvasSurface(pageBg), RectangleShape)
            .padding(horizontal = Dimens.spacingXl),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                Box(
                    modifier = Modifier
                        .size(HomeBadgeSize)
                        .surface(engine.surface(SurfaceSlot.Badge), badgeShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = iconPack.resolve(MioIconKey.ToolBrowser),
                        contentDescription = null,
                        modifier = Modifier.size(QuickLinkIconSize),
                        tint = engine.badgeContentColor(),
                    )
                }
                Text(
                    text = stringResource(R.string.browser_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.styleColors.colorScheme.onSurface,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HomeSearchHeight)
                        .surface(engine.surface(SurfaceSlot.ControlInset), pillShape),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(pillShape)
                            .clickable(role = Role.Button, onClick = onOpenAddress)
                            .padding(horizontal = Dimens.spacingL),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    ) {
                        Icon(
                            imageVector = iconPack.resolve(MioIconKey.Search),
                            contentDescription = null,
                            modifier = Modifier.size(BrowserWindowDimens.icon),
                            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.browser_address_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BrowserBlankTabPreview() {
    MioTheme { BrowserBlankTab(onOpenAddress = {}) }
}
