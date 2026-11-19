package com.mine.minechat.feature.imagegen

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
import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.core.model.generation.AdvancedImageProtocol
import com.mine.minechat.core.model.generation.formats
import kotlinx.serialization.Serializable
import org.koin.androidx.compose.koinViewModel

@Serializable
data class ImageProfileEditRoute(val id: String) : NavKey

@Composable
fun AdvancedImageProfileEditScreen(route: ImageProfileEditRoute, onBack: () -> Unit, vm: AdvancedImageProfilesViewModel = koinViewModel()) {
    val id = route.id
    var revision by remember(id) { mutableIntStateOf(0) }
    val saved = { revision += 1 }
    val entry by key(id) {
        produceState<Result<AdvancedImageAccess?>?>(null, revision) {
            value = try { Result.success(vm.access(id)) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) { Result.failure(failure) }
        }
    }
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val access = entry?.getOrNull()
    if (access != null && access.profile.protocol == AdvancedImageProtocol.COMFYUI) {
        ComfyProfileEditorScreen(id, access.profile.name, access.profile.baseUrl, access.apiKey,
            ImageProfileTemplate.COMFY.requestPath, access.profile.workflow, false, busy, onBack, status, { key,name,url,secret,graph -> vm.saveComfy(key,name,url,secret,graph,saved) },
            { vm.delete(it,onBack) })
        return
    }
    SettingsPage(title = access?.profile?.name.orEmpty(), onBack = onBack) {
        when {
            entry == null -> Text("正在读取配置…")
            entry?.isFailure == true -> Text("无法读取图片配置，请返回后重试")
            access == null -> Text("该配置已删除")
            else -> {
                val protocol = access.profile.protocol
                ProfileForm(ImageProfileTemplate.forProtocol(protocol), access, busy, save = { key, name, url, secret, wire, ratio ->
                    vm.save(protocol, key, name, url, secret, wire, ratio, saved)
                }, delete = { vm.delete(it, onBack) }, test = vm::test)
            }
        }
        status?.let { Text(it) }
    }
}

@Composable
private fun ProfileForm(template: ImageProfileTemplate, access: AdvancedImageAccess, busy: Boolean,
    save: (String, String, String, String, String, String) -> Unit, delete: (String) -> Unit, test: (String) -> Unit) {
    val profile = access.profile
    val key = profile.id
    var name by rememberSaveable(key) { mutableStateOf(profile.name) }
    var wire by rememberSaveable(key) { mutableStateOf(profile.wireId) }
    var url by remember(key) { mutableStateOf(profile.baseUrl) }
    var secret by remember(key) { mutableStateOf(access.apiKey) }
    var ratio by rememberSaveable(key) { mutableStateOf(profile.aspectRatio) }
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
    SheetDetailSection("图像参数") {
        ProfileTextField("请求模型标识", wire, { wire = it }, supportingText = template.hint)
        ProfileChoiceRow("默认宽高比", ratio, template.protocol.formats.keys.map { it to it }) { ratio = it }
    }
    Button(enabled = !busy && name.isNotBlank(),
        onClick = { save(key, name, url, secret, wire, ratio) }) { Text("保存") }
    val saved = url.trim().trimEnd('/') == profile.baseUrl && secret.trim() == access.apiKey && wire.trim() == profile.wireId && ratio == profile.aspectRatio
    TextButton(enabled = !busy && saved,
        onClick = { test(key) }) { Text("测试已保存配置（会调用服务，不入库）") }
    TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("删除配置") }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("删除此配置？") },
        text = { Text("已有绑定将失效，不影响简单模型和已生成图片。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; delete(key) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
}

@Preview
@Composable
private fun ProfileFormPreview() {
    val template = ImageProfileTemplate.OPENAI
    val profile = AdvancedImageProfile("preview", template.initialName, template.addressExample, "", protocol = template.protocol)
    Column { ProfileForm(template, AdvancedImageAccess(profile, ""), false, { _, _, _, _, _, _ -> }, {}, {}) }
}
