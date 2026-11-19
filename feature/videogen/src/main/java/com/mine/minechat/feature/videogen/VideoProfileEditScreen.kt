package com.mine.minechat.feature.videogen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.domain.repository.VideoAccess
import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.core.model.generation.VideoProfile
import kotlinx.serialization.Serializable
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

@Serializable
data class VideoProfileEditRoute(val id: String) : VideoEditorRoute

@Serializable
data class VideoProfileCreateRoute(val protocol: VideoProtocol) : VideoEditorRoute

sealed interface VideoEditorRoute : NavKey

@Composable
fun VideoProfileEditScreen(route: VideoEditorRoute, onBack: () -> Unit, vm: VideoProfilesViewModel = koinViewModel()) {
    val id = (route as? VideoProfileEditRoute)?.id
    val entry by key(route) {
        produceState<Result<VideoAccess?>?>(null) {
            value = try { Result.success(id?.let { vm.access(it) }) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) { Result.failure(failure) }
        }
    }
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    SettingsPage(title = "视频配置", onBack = onBack) {
        val access = entry?.getOrNull()
        when {
            entry == null -> Text("正在读取配置…")
            entry?.isFailure == true -> Text("无法读取视频配置，请返回后重试")
            id != null && access == null -> Text("该配置已删除")
            else -> {
                val protocol = when (route) {
                    is VideoProfileCreateRoute -> route.protocol
                    is VideoProfileEditRoute -> requireNotNull(access).profile.protocol
                }
                ProfileForm(VideoProfileTemplate.forProtocol(protocol), access, busy, save = { form ->
                    vm.save(protocol, form, onBack)
                }, delete = { vm.delete(it, onBack) })
            }
        }
        status?.let { Text(it) }
    }
}

@Composable
private fun ProfileForm(template: VideoProfileTemplate, access: VideoAccess?, busy: Boolean,
    save: (VideoForm) -> Unit, delete: (String) -> Unit) {
    val profile = access?.profile
    val key = rememberSaveable(profile?.id) { profile?.id ?: UUID.randomUUID().toString() }
    var name by rememberSaveable(key) { mutableStateOf(profile?.name.orEmpty()) }
    var wire by rememberSaveable(key) { mutableStateOf(profile?.wireId.orEmpty()) }
    var url by remember(key) { mutableStateOf(profile?.baseUrl ?: template.addressExample) }
    var secret by remember(key) { mutableStateOf(access?.apiKey.orEmpty()) }
    var ratio by rememberSaveable(key) { mutableStateOf(profile?.aspectRatio ?: "16:9") }
    var duration by rememberSaveable(key) { mutableStateOf(profile?.duration) }
    var resolution by rememberSaveable(key) { mutableStateOf(profile?.resolution) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    EditorTextField(label = "配置名称", value = name, onValueChange = { name = it })
    Text("协议：${template.title}")
    EditorTextField(label = "API 地址", value = url, onValueChange = { url = it }, keyboardType = KeyboardType.Uri,
        placeholder = template.addressExample, supportingText = "填写本配置的基础地址，含版本路径，不含操作路径。")
    EditorTextField(label = "API Key", value = secret, onValueChange = { secret = it }, keyboardType = KeyboardType.Password,
        visualTransformation = PasswordVisualTransformation(), supportingText = "仅用于此视频配置。")
    EditorTextField(label = "请求模型标识", value = wire, onValueChange = { wire = it }, supportingText = template.hint)
    ProfileChoice("默认宽高比：$ratio", VideoProfile.ratios.map { it to it }) { ratio = it }
    ProfileChoice("时长：" + (duration?.let { "$it 秒" } ?: "模型默认"),
        listOf("" to "模型默认") + VideoProfile.durations.map { it.toString() to "$it 秒" }) { duration = it.toIntOrNull() }
    ProfileChoice("分辨率：" + (resolution ?: "模型默认"),
        listOf("" to "模型默认") + VideoProfile.resolutions.map { it to it }) { resolution = it.ifEmpty { null } }
    Button(enabled = !busy && name.isNotBlank() && wire.isNotBlank() && url.isNotBlank() && secret.isNotBlank(),
        onClick = { save(VideoForm(key, name, url, secret, wire, ratio, duration, resolution)) }) { Text("保存") }
    if (profile != null) {
        TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("删除视频配置") }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("删除此视频配置？") },
        text = { Text("已有绑定将失效，已保存的视频可以继续播放。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; delete(key) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
}

@Composable
private fun ProfileChoice(label: String, choices: List<Pair<String, String>>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = choices.isNotEmpty(), onClick = { open = true }) { Text(label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (id, title) -> DropdownMenuItem(text = { Text(title) }, onClick = { open = false; select(id) }) }
        }
    }
}

@Preview
@Composable
private fun ProfileFormPreview() = Column { ProfileForm(VideoProfileTemplate.ARK, null, false, {}, {}) }
