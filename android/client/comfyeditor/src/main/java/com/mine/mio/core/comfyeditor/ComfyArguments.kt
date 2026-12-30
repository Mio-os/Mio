package com.mine.mio.core.comfyeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mine.mio.core.comfy.ComfyWorkflow
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.readStreamBounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

private val ImagePickerCorner = 12.dp
private val ImagePickerIconSize = 18.dp
private const val MAX_COMFY_IMAGE_BYTES = 20 * 1024 * 1024
private const val COMFY_ARGS_TAG = "ComfyArguments"

@Composable
fun ComfyArguments(
    graph: ComfyWorkflow,
    values: Map<String, String>,
    update: (String, String) -> Unit,
    inlineChoiceExpand: Boolean = false,
) {
    val media = koinInject<MioApi>().media.library
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        for (p in graph.parameters.filterNot { it.key == "prompt" && it.type == "string" }) key(p.key) {
            val value = values[p.key] ?: p.default?.toString()?.trim('"').orEmpty()
            val label = p.description.ifBlank { p.key }
            when {
                p.type == "image" -> {
                    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                        if (uri != null) scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) {
                                    requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                                        readStreamBounded(stream, MAX_COMFY_IMAGE_BYTES, "图片体积超过 20 MB 上限")
                                    }
                                }
                                val ref = withContext(Dispatchers.IO) {
                                    media.importImage(
                                        ImageBytes { out -> out.write(bytes) },
                                        label,
                                    )
                                }
                                update(p.key, ref)
                                error = ""
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (e: Exception) {
                                MineLog.w(COMFY_ARGS_TAG, "读取 Comfy 参数图片失败: key=${p.key}", e)
                                error = e.message?.takeIf { it.isNotBlank() } ?: "无法读取图片"
                            }
                        }
                    }
                    ImageArgumentRow(label = label, selected = value.isNotBlank(), onPick = { picker.launch("image/*") })
                }
                p.type == "boolean" -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                    MioSwitch(checked = value.toBoolean(), onCheckedChange = { update(p.key, it.toString()) })
                }
                p.choices.isNotEmpty() -> ComfyChoiceField(
                    label = label,
                    value = value,
                    choices = p.choices,
                    inlineExpand = inlineChoiceExpand,
                    onSelect = { update(p.key, it) },
                )
                else -> EditorTextField(label = label, value = value, onValueChange = { update(p.key, it) })
            }
        }
        if (error.isNotBlank()) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
        }
    }
}

@Composable
private fun ImageArgumentRow(label: String, selected: Boolean, onPick: () -> Unit) {
    val colors = MaterialTheme.styleColors.colorScheme
    val shape = MaterialTheme.mioShapes.shapeFor(ImagePickerCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(role = Role.Button, onClick = onPick)
                .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.compact),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.AttachImage),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(ImagePickerIconSize),
            )
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = if (selected) "已选择" else "选择图片",
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) colors.primary else MaterialTheme.textColors.secondary,
            )
        }
    }
}
