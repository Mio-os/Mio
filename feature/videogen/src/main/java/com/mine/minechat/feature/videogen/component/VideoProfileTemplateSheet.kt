package com.mine.minechat.feature.videogen.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.component.providerBrandIconSpec
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.feature.videogen.VideoProfileTemplate

@Composable
internal fun VideoProfileTemplateSheet(onSelect: (VideoProtocol) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) { VideoTemplateOptions(onSelect) }
}

@Composable
private fun VideoTemplateOptions(onSelect: (VideoProtocol) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(horizontal = Dimens.spacingL).padding(bottom = Dimens.spacingXl)) {
        Text("选择视频生成模板", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = Dimens.spacingS))
        VideoProfileTemplate.entries.forEach { template ->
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
private fun VideoTemplateOptionsPreview() = VideoTemplateOptions {}
