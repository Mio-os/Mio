package com.mine.minechat.feature.pets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.pets.overlay.PetOverlayPhase
import com.mine.minechat.feature.pets.overlay.PetOverlayStatus

@Composable
internal fun PetsScreen(
    catalog: PetsCatalog,
    status: PetOverlayStatus,
    bottomInset: Dp,
    onModels: () -> Unit,
    onConfig: () -> Unit,
    onToggle: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(
            start = Dimens.pageSideInset, end = Dimens.pageSideInset, top = Dimens.spacingL, bottom = bottomInset,
        ),
    ) {
        PetStartupHeader(onModels, onConfig)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PetStartControl(catalog, status, onToggle)
        }
    }
}

@Composable
private fun PetStartupHeader(onModels: () -> Unit, onConfig: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "桌宠", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold, color = MaterialTheme.textColors.primary,
        )
        PetSettingsMenu(onModels, onConfig)
    }
}

@Composable
private fun PetSettingsMenu(onModels: () -> Unit, onConfig: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    AppPopover(expanded = expanded, onDismiss = { expanded = false }) {
        TextButton(onClick = { expanded = true }) { Text("设置") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, properties = PopupProperties(focusable = false)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                TextButton(onClick = {
                    expanded = false
                    onModels()
                }) { Text("模型") }
                TextButton(onClick = {
                    expanded = false
                    onConfig()
                }) { Text("绑定") }
            }
        }
    }
}

@Composable
private fun PetStartControl(catalog: PetsCatalog, status: PetOverlayStatus, onToggle: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        val summary = listOfNotNull(catalog.model?.name, catalog.assistant?.name?.takeIf(String::isNotBlank))
        if (summary.isNotEmpty()) Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onToggle, enabled = catalog.loaded && !status.busy) {
            Text(when (status.phase) {
                PetOverlayPhase.Stopped -> "启动桌宠"
                PetOverlayPhase.Starting -> "启动中"
                PetOverlayPhase.Running -> "停止桌宠"
                PetOverlayPhase.Stopping -> "停止中"
            })
        }
        status.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Preview
@Composable
private fun PetsScreenPreview() {
    MineChatTheme { PetsScreen(PetsCatalog(loaded = true), PetOverlayStatus(), 0.dp, {}, {}, {}) }
}
