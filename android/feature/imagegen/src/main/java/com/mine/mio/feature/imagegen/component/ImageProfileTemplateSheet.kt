package com.mine.mio.feature.imagegen.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.component.providerBrandIconSpec
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.feature.imagegen.ImageProfileTemplate
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun ImageProfileTemplateSheet(onSelect: (AdvancedImageProtocol) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    MioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) { ImageTemplateOptions(onSelect) }
}

@Composable
private fun ImageTemplateOptions(onSelect: (AdvancedImageProtocol) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(horizontal = MaterialTheme.mioSpacing.l).padding(bottom = MaterialTheme.mioSpacing.xxl)) {
        Text("选择图片生成模板", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.s))
        ImageProfileTemplate.entries.forEach { template ->
            EntityOptionRow(
                name = template.title,
                subtitle = template.requestPath,
                icon = providerBrandIconSpec(template.iconName),
                subtitleMaxLines = Int.MAX_VALUE,
                selected = false,
                onClick = { onSelect(template.protocol) },
            )
        }
    }
}

@Preview
@Composable
private fun ImageTemplateOptionsPreview() = ImageTemplateOptions {}
