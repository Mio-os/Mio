package com.mine.minechat.feature.videogen

import com.mine.minechat.core.designsystem.component.SheetDetailSection
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.designsystem.component.ProfileConnectionSection
import com.mine.minechat.core.designsystem.component.ProfileTemplatePath
import com.mine.minechat.core.designsystem.component.ProfileTextField
import com.mine.minechat.core.designsystem.component.ProfileChoiceRow
import com.mine.minechat.core.comfyeditor.ComfyProfileEditorScreen
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.domain.repository.VideoAccess
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.VideoProtocol
import kotlinx.serialization.Serializable
import org.koin.androidx.compose.koinViewModel

@Serializable
data class VideoProfileEditRoute(val id: String) : NavKey

@Composable
fun VideoProfileEditScreen(route: VideoProfileEditRoute, onBack: () -> Unit, vm: VideoProfilesViewModel = koinViewModel()) {
    val id = route.id
    var revision by remember(id) { mutableIntStateOf(0) }
    val saved = { revision += 1 }
    val entry by key(id) {
        produceState<Result<VideoAccess?>?>(null, revision) {
            value = try { Result.success(vm.access(id)) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) { Result.failure(failure) }
        }
    }
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val access = entry?.getOrNull()
    if (access != null && access.profile.protocol == VideoProtocol.COMFYUI) {
        ComfyProfileEditorScreen(id, access.profile.name, access.profile.baseUrl, access.apiKey,
            VideoProfileTemplate.COMFY.requestPath, access.profile.workflow, true, busy, onBack, status, { key,name,url,secret,graph -> vm.saveComfy(key,name,url,secret,graph,saved) },
            { vm.delete(it,onBack) })
        return
    }
    SettingsPage(title = access?.profile?.name.orEmpty(), onBack = onBack) {
        when {
            entry == null -> Text("正在读取配置…")
            entry?.isFailure == true -> Text("无法读取视频配置，请返回后重试")
            access == null -> Text("该配置已删除")
            else -> {
                val protocol = access.profile.protocol
                ProfileForm(VideoProfileTemplate.forProtocol(protocol), access, busy, save = { form ->
                    vm.save(protocol, form, saved)
                }, delete = { vm.delete(it, onBack) })
            }
        }
        status?.let { Text(it) }
    }
}

@Composable
private fun ProfileForm(template: VideoProfileTemplate, access: VideoAccess, busy: Boolean,
    save: (VideoForm) -> Unit, delete: (String) -> Unit) {
    val profile = access.profile
    val key = profile.id
    var name by rememberSaveable(key) { mutableStateOf(profile.name) }
    var wire by rememberSaveable(key) { mutableStateOf(profile.wireId) }
    var url by rememberSaveable(key) { mutableStateOf(profile.baseUrl) }
    var secret by remember(key) { mutableStateOf(access.apiKey) }
    var ratio by rememberSaveable(key) { mutableStateOf(profile.aspectRatio) }
    var duration by rememberSaveable(key) { mutableStateOf(profile.duration) }
    var resolution by rememberSaveable(key) { mutableStateOf(profile.resolution) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    SheetDetailSection("基本信息") {
        ProfileTextField("配置名称", name, { name = it }, inline = true)
        ReadOnlyFieldRow("协议", template.title)
    }
    ProfileConnectionSection(
        address = { ProfileTextField("API 地址", url, { url = it }, keyboardType = KeyboardType.Uri,
            placeholder = template.addressExample) },
        path = { ProfileTemplatePath(template.requestPath) },
        keyField = { ProfileTextField("API Key", secret, { secret = it }, keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation()) },
    )
    SheetDetailSection("视频参数") {
        ProfileTextField("请求模型标识", wire, { wire = it }, supportingText = template.hint)
        ProfileChoiceRow("默认宽高比", ratio, template.protocol.ratios.map { it to it }) { ratio = it }
        ProfileChoiceRow("时长", duration?.let { "$it 秒" } ?: "模型默认",
            listOf("" to "模型默认") + template.protocol.durations.map { it.toString() to "$it 秒" }) { duration = it.toIntOrNull() }
        ProfileChoiceRow("分辨率", resolution ?: "模型默认",
            listOf("" to "模型默认") + template.protocol.resolutions.map { it to it }) { resolution = it.ifEmpty { null } }
    }
    Button(enabled = !busy && name.isNotBlank(),
        onClick = { save(VideoForm(key, name, url, secret, wire, ratio, duration, resolution)) }) { Text("保存") }
    TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("删除视频配置") }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("删除此视频配置？") },
        text = { Text("已有绑定将失效，已保存的视频可以继续播放。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; delete(key) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
}

@Preview
@Composable
private fun ProfileFormPreview() {
    val template = VideoProfileTemplate.ARK
    val profile = VideoProfile("preview", template.initialName, template.addressExample, "", protocol = template.protocol)
    Column { ProfileForm(template, VideoAccess(profile, ""), false, {}, {}) }
}
