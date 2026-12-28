package com.mine.mio.feature.videogen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.comfyeditor.ComfyProfileEditorScreen
import com.mine.mio.core.designsystem.component.CenteredLoadingIndicator
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.ProfileChoiceRow
import com.mine.mio.core.designsystem.component.ProfileConnectionSection
import com.mine.mio.core.designsystem.component.ReadOnlyFieldRow
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.domain.repository.VideoAccess
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.model.generation.effectivePath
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
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(vm) { vm.events.collect { snackbar.show(it) } }
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val access = entry?.getOrNull()
    if (access != null && access.profile.protocol == VideoProtocol.COMFYUI) {
        ComfyProfileEditorScreen(id, access.profile.name, access.profile.baseUrl, access.apiKey,
            VideoProfileTemplate.COMFY.requestPath, access.profile.workflow, true, busy, onBack, status,
            { key, name, url, secret, graph -> vm.saveComfy(key, name, url, secret, graph, saved) })
        return
    }
    if (access != null) {
        VideoProfileEditorScaffold(access, busy, onBack) { form ->
            vm.save(access.profile.protocol, form, saved)
        }
        return
    }
    SettingsPage(title = "", onBack = onBack, contentScrollable = false) {
        when {
            entry == null -> CenteredLoadingIndicator(modifier = Modifier.fillMaxSize())
            entry?.isFailure == true -> EmptyStateHint(
                text = "无法读取视频配置，请返回后重试",
                modifier = Modifier.fillMaxSize(),
            )
            else -> EmptyStateHint(
                text = "该配置已删除",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun VideoProfileEditorScaffold(
    access: VideoAccess,
    busy: Boolean,
    onBack: () -> Unit,
    onSave: (VideoForm) -> Unit,
) {
    val profile = access.profile
    val template = VideoProfileTemplate.forProtocol(profile.protocol)
    val key = profile.id
    var name by rememberSaveable(key) { mutableStateOf(profile.name) }
    var wire by rememberSaveable(key) { mutableStateOf(profile.wireId) }
    var url by rememberSaveable(key) { mutableStateOf(profile.baseUrl) }
    var path by rememberSaveable(key) { mutableStateOf(profile.effectivePath()) }
    var secret by remember(key) { mutableStateOf(access.apiKey) }
    var ratio by rememberSaveable(key) { mutableStateOf(profile.aspectRatio) }
    var duration by rememberSaveable(key) { mutableStateOf(profile.duration) }
    var resolution by rememberSaveable(key) { mutableStateOf(profile.resolution) }

    SettingsPage(
        title = profile.name,
        onBack = onBack,
        topBarActions = {
            MioTextButton(
                enabled = !busy && name.isNotBlank(),
                onClick = { onSave(VideoForm(key, name, url, secret, wire, ratio, duration, resolution, path)) },
            ) {
                Text("保存")
            }
        },
    ) {
        ProfileForm(
            template = template,
            name = name,
            onNameChange = { name = it },
            url = url,
            onUrlChange = { url = it },
            path = path,
            onPathChange = { path = it },
            secret = secret,
            onSecretChange = { secret = it },
            wire = wire,
            onWireChange = { wire = it },
            ratio = ratio,
            onRatioChange = { ratio = it },
            duration = duration,
            onDurationChange = { duration = it },
            resolution = resolution,
            onResolutionChange = { resolution = it },
        )
    }
}

@Composable
private fun ProfileForm(
    template: VideoProfileTemplate,
    name: String,
    onNameChange: (String) -> Unit,
    url: String,
    onUrlChange: (String) -> Unit,
    path: String,
    onPathChange: (String) -> Unit,
    secret: String,
    onSecretChange: (String) -> Unit,
    wire: String,
    onWireChange: (String) -> Unit,
    ratio: String,
    onRatioChange: (String) -> Unit,
    duration: Int?,
    onDurationChange: (Int?) -> Unit,
    resolution: String?,
    onResolutionChange: (String?) -> Unit,
) {
    SheetDetailSection("基本信息") {
        EditorTextField("名称", name, onNameChange)
        ReadOnlyFieldRow("协议", template.title)
    }
    ProfileConnectionSection(
        address = {
            EditorTextField("API 地址", url, onUrlChange, keyboardType = KeyboardType.Uri,
                placeholder = template.addressExample)
        },
        path = {
            EditorTextField("路径", path, onPathChange, placeholder = template.requestPath)
        },
        keyField = {
            EditorTextField("API Key", secret, onSecretChange, keyboardType = KeyboardType.Password,
                visualTransformation = PasswordVisualTransformation())
        },
    )
    SheetDetailSection("视频参数") {
        EditorTextField("请求模型标识", wire, onWireChange, supportingText = template.hint)
        ProfileChoiceRow("默认宽高比", ratio, template.protocol.ratios.map { it to it }, onRatioChange)
        ProfileChoiceRow("时长", duration?.let { "$it 秒" } ?: "模型默认",
            listOf("" to "模型默认") + template.protocol.durations.map { it.toString() to "$it 秒" }) { onDurationChange(it.toIntOrNull()) }
        ProfileChoiceRow("分辨率", resolution ?: "模型默认",
            listOf("" to "模型默认") + template.protocol.resolutions.map { it to it }) { onResolutionChange(it.ifEmpty { null }) }
    }
}

@Preview
@Composable
private fun ProfileFormPreview() {
    val template = VideoProfileTemplate.ARK
    val profile = VideoProfile("preview", template.initialName, template.addressExample, "", protocol = template.protocol)
    Column {
        ProfileForm(template, profile.name, {}, profile.baseUrl, {}, template.requestPath, {}, "", {}, "", {}, profile.aspectRatio, {}, null, {}, null, {})
    }
}
