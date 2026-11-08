package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.feature.settings.component.MaterialSpecEditor
import org.koin.androidx.compose.koinViewModel

// 材质编辑器（P5）：全局档 + 槽位覆盖（按需诞生，D17）；配置即时持久化、全应用即时生效
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaterialEditorScreen(onBack: () -> Unit) {
    val viewModel: MaterialEditorViewModel = koinViewModel()
    val config by viewModel.config.collectAsStateWithLifecycle()
    var editingSlot by remember { mutableStateOf<SurfaceSlot?>(null) }

    SettingsPage(title = stringResource(R.string.settings_material_editor), onBack = onBack) {
        Text(
            text = stringResource(R.string.material_global),
            style = MaterialTheme.typography.labelLarge,
        )
        MaterialSpecEditor(
            spec = config.global,
            onSpecChange = viewModel::setGlobal,
            showFollowDefault = true,
        )
        CardGroup(title = { Text(stringResource(R.string.material_slots)) }) {
            SurfaceSlot.entries.forEach { slot ->
                item(
                    onClick = { editingSlot = slot },
                    headlineContent = { Text(stringResource(slotLabel(slot))) },
                    supportingContent = {
                        Text(
                            text = stringResource(
                                if (config.slotOverrides.containsKey(slot.name)) {
                                    R.string.material_slot_overridden
                                } else {
                                    R.string.material_slot_following
                                },
                            ),
                        )
                    },
                )
            }
        }
        TextButton(onClick = viewModel::clearAll, modifier = Modifier.fillMaxWidth()) {
            Text(text = stringResource(R.string.material_clear_all))
        }
    }

    editingSlot?.let { slot ->
        ModalBottomSheet(onDismissRequest = { editingSlot = null }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(slotLabel(slot)),
                    style = MaterialTheme.typography.titleMedium,
                )
                MaterialSpecEditor(
                    spec = config.slotOverrides[slot.name],
                    onSpecChange = { viewModel.setSlotOverride(slot, it) },
                    showFollowDefault = true,
                )
            }
        }
    }
}

// 槽位显示名（13 槽冻结契约的中文标签）
private fun slotLabel(slot: SurfaceSlot): Int = when (slot) {
    SurfaceSlot.AssistantBubble -> R.string.material_slot_assistant_bubble
    SurfaceSlot.UserBubble -> R.string.material_slot_user_bubble
    SurfaceSlot.Composer -> R.string.material_slot_composer
    SurfaceSlot.Thinking -> R.string.material_slot_thinking
    SurfaceSlot.Summary -> R.string.material_slot_summary
    SurfaceSlot.CodeBlock -> R.string.material_slot_code_block
    SurfaceSlot.Details -> R.string.material_slot_details
    SurfaceSlot.ImageBlock -> R.string.material_slot_image_block
    SurfaceSlot.SnackbarSuccess -> R.string.material_slot_snackbar_success
    SurfaceSlot.SnackbarError -> R.string.material_slot_snackbar_error
    SurfaceSlot.BottomBar -> R.string.material_slot_bottom_bar
    SurfaceSlot.FoldedBox -> R.string.material_slot_folded_box
    SurfaceSlot.FoldedBoxDialog -> R.string.material_slot_folded_box_dialog
}
