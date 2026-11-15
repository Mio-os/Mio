package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.EntityIconBackground
import com.mine.minechat.core.designsystem.component.EntityIconStyle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.provider.ProviderTemplate
import com.mine.minechat.feature.provider.R

@Composable
internal fun ProviderTemplateSheet(
    onSelect: (ProviderTemplate) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.provider_template_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(bottom = Dimens.spacingXl),
            ) {
                items(ProviderTemplate.entries, key = { it.name }) { template ->
                    ProviderTemplateRow(template, onClick = { onSelect(template) })
                }
            }
        }
    }
}

@Composable
private fun ProviderTemplateRow(template: ProviderTemplate, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            EntityIcon(
                name = template.iconName,
                type = BrandIconType.Provider,
                style = EntityIconStyle(
                    size = Dimens.entityOptionRowAvatarSize,
                    contentSize = Dimens.entityOptionRowAvatarSize,
                    background = EntityIconBackground.None,
                ),
            )
        },
        headlineContent = { Text(template.channel?.title ?: providerTypeName(template.type)) },
        supportingContent = {
            Text(stringResource(template.subtitle), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ProviderTemplateSheetPreview() {
    MineChatTheme {
        ProviderTemplateSheet(onSelect = {}, onDismiss = {})
    }
}
