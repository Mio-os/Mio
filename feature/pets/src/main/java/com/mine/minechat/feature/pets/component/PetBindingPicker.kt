package com.mine.minechat.feature.pets.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.feature.pets.PetsCatalog

@Composable
internal fun PetBindingPicker(
    catalog: PetsCatalog, onBind: (String, String?) -> Unit, onClose: () -> Unit,
) {
    var assistantId by remember { mutableStateOf<String?>(null) }
    val selected = assistantId
    if (selected == null) {
        SingleOptionPickerDialog(
            title = "选择助手",
            options = catalog.assistants.map { OptionPickerItem(it.id, it.name.ifBlank { "未命名助手" }) },
            selectedId = catalog.assistant?.id,
            onSelect = { assistantId = it },
            onDismiss = { if (assistantId == null) onClose() },
            emptyMessage = "暂无",
        )
    } else {
        val sessions = catalog.sessions.filter { it.assistantId == selected }.map {
            OptionPickerItem(it.id, it.title.ifBlank { "未命名会话" })
        }
        SingleOptionPickerDialog(
            title = "选择会话",
            options = listOf(OptionPickerItem(NewSession, "新建桌宠会话")) + sessions,
            selectedId = if (catalog.assistant?.id == selected) catalog.session?.id else null,
            onSelect = { onBind(selected, it.takeUnless { id -> id == NewSession }) },
            onDismiss = onClose,
        )
    }
}

private const val NewSession = ""
