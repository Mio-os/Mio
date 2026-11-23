package com.mine.mio.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserElement
import com.mine.mio.core.browser.BrowserSnapshot
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.MioTheme

private val horizontal = 12.dp
private val spacing = 8.dp
private val vertical = 4.dp

@Composable
internal fun BrowserTargets(snapshot: BrowserSnapshot?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }
    val items = remember(snapshot, query, kind, loaded) {
        snapshot?.filtered(query.trim(), kind, loaded = loaded)?.toList().orEmpty()
    }
    Surface(modifier, color = MaterialTheme.colorScheme.surface) {
        Column {
            EditorTextField(stringResource(R.string.browser_search), query, { query = it }, Modifier.padding(horizontal = horizontal))
            BrowserChipRow {
                for (filter in BrowserFilter.entries) {
                    BrowserChip(filter.label, kind == filter.kind, { kind = filter.kind })
                }
                BrowserChip(R.string.browser_loaded, loaded, { loaded = !loaded })
            }
            if (items.isEmpty()) Text(stringResource(R.string.browser_empty), Modifier.padding(horizontal))
            LazyColumn {
                items(items, key = { it.id }) { item ->
                    BrowserTargetRow(item) { onSelect(item.id) }
                    HorizontalDivider()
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
    Column(
        Modifier.fillMaxWidth().heightIn(min = BrowserTouchTarget)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = horizontal, vertical = vertical),
        verticalArrangement = Arrangement.Center,
    ) {
        ScrollableSingleLineText(
            text = "#${element.id}  ${element.name.ifBlank { type }}",
            modifier = Modifier.fillMaxWidth(),
        )
        Text(details, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BrowserChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = horizontal),
        horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun BrowserChip(label: Int, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    FilterChip(selected, onClick, { Text(stringResource(label)) }, Modifier.heightIn(min = BrowserTouchTarget), enabled = enabled)
}

private enum class BrowserFilter(val kind: String, val label: Int) {
    All("", R.string.browser_all), Input("input", R.string.browser_input), Button("button", R.string.browser_button),
    Link("link", R.string.browser_link), Select("select", R.string.browser_select), Toggle("toggle", R.string.browser_toggle),
}

@Preview
@Composable
private fun BrowserTargetsPreview() {
    MioTheme { BrowserTargets(null, {}) }
}
