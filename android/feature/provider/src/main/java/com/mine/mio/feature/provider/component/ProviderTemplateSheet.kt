package com.mine.mio.feature.provider.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.providerBrandIconSpec
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.provider.ProviderTemplate
import com.mine.mio.feature.provider.R
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun ProviderTemplateSheet(
    onSelect: (ProviderTemplate) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    MioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.provider_template_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.l, vertical = MaterialTheme.mioSpacing.s),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = MaterialTheme.mioSpacing.l,
                    end = MaterialTheme.mioSpacing.l,
                    bottom = MaterialTheme.mioSpacing.xxl,
                ),
            ) {
                items(ProviderTemplate.entries, key = { it.id }) { template ->
                    EntityOptionRow(
                        name = template.label,
                        subtitle = template.path.ifBlank { template.type.defaultPath },
                        icon = providerBrandIconSpec(template.iconName),
                        selected = false,
                        onClick = { onSelect(template) },
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderTemplateSheetPreview() {
    MioTheme {
        ProviderTemplateSheet(onSelect = {}, onDismiss = {})
    }
}
