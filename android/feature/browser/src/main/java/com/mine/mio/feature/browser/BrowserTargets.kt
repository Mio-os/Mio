package com.mine.mio.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserElement
import com.mine.mio.core.browser.BrowserSnapshot
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val TargetDividerThickness = 0.5.dp
private val TargetTagPadV = 3.dp

private val SheetTopCorner = 24.dp
private val DragHandleWidth = 36.dp
private val DragHandleHeight = 4.dp

/** AI 页面可点元素半屏底部浮层（不顶替整屏网页，可按名称/类型/屏外筛选并直选引用回填对话）。 */
@Composable
internal fun BrowserTargetsSheet(
    snapshot: BrowserSnapshot?,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }
    val items = remember(snapshot, query, kind, loaded) {
        snapshot?.filtered(query.trim(), kind, loaded = loaded)?.toList().orEmpty()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .surface(mediaScrimSurface(MaterialTheme.styleColors.colorScheme.scrim.copy(alpha = 0.36f)), RectangleShape)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val sheetShape = MaterialTheme.mioShapes.shapeFor(
            topStart = SheetTopCorner,
            topEnd = SheetTopCorner,
            bottomEnd = 0.dp,
            bottomStart = 0.dp,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface), sheetShape)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}),
        ) {
            Column(Modifier.fillMaxSize().clip(sheetShape)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Dimens.spacingS, bottom = Dimens.spacingXs),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(DragHandleWidth)
                            .height(DragHandleHeight)
                            .surface(
                                dataTrackSurface(MaterialTheme.styleColors.colorScheme.outlineVariant),
                                MaterialTheme.mioShapes.pill,
                            ),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Dimens.spacingM, end = Dimens.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.browser_targets_sheet_title, items.size),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    MioTextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.browser_done))
                    }
                }
                EditorTextField(
                    label = stringResource(R.string.browser_search),
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.padding(horizontal = Dimens.spacingM),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (filter in BrowserFilter.entries) {
                        MioChip(
                            selected = kind == filter.kind,
                            onClick = { kind = filter.kind },
                            label = { Text(stringResource(filter.label)) },
                        )
                    }
                    MioChip(
                        selected = loaded,
                        onClick = { loaded = !loaded },
                        label = { Text(stringResource(R.string.browser_loaded)) },
                    )
                }
                MioDivider(
                    thickness = TargetDividerThickness,
                    color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                if (items.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.browser_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        items(items, key = { it.id }) { item ->
                            BrowserTargetRow(item) { onSelect(item.id) }
                            MioDivider(
                                thickness = TargetDividerThickness,
                                color = MaterialTheme.styleColors.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserTargetRow(element: BrowserElement, onClick: () -> Unit) {
    val kind = BrowserFilter.entries.firstOrNull { it.kind == element.kind } ?: BrowserFilter.Button
    val type = stringResource(kind.label)
    val details = buildList {
        add(type)
        if (element.region.isNotBlank()) add(element.region)
        if (element.disabled) add(stringResource(R.string.browser_disabled))
        if (element.manual) add(stringResource(R.string.browser_needs_user))
        if (element.visibility == "covered") add(stringResource(R.string.browser_covered))
        if (element.visibility == "offscreen") add(stringResource(R.string.browser_offscreen))
    }.joinToString(" · ")
    val engine = LocalSurfaceEngine.current
    val badgeShape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.smallCorner)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = BrowserTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Box(
            modifier = Modifier.surface(engine.surface(SurfaceSlot.Badge), badgeShape),
        ) {
            Text(
                text = "#${element.id}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = engine.badgeContentColor(),
                modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.s, vertical = TargetTagPadV),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            ScrollableSingleLineText(
                text = element.name.ifBlank { type },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = details,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private enum class BrowserFilter(val kind: String, val label: Int) {
    All("", R.string.browser_all),
    Input("input", R.string.browser_input),
    Button("button", R.string.browser_button),
    Link("link", R.string.browser_link),
    Select("select", R.string.browser_select),
    Toggle("toggle", R.string.browser_toggle),
}

@Preview(showBackground = true)
@Composable
private fun BrowserTargetsSheetPreview() {
    MioTheme { BrowserTargetsSheet(snapshot = null, onSelect = {}, onDismiss = {}) }
}
