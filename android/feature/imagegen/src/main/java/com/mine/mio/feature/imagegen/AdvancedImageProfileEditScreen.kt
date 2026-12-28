package com.mine.mio.feature.imagegen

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
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.effectivePath
import com.mine.mio.core.model.generation.formats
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
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(vm) { vm.events.collect { snackbar.show(it) } }
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val testing by vm.testing.collectAsStateWithLifecycle()
    val access = entry?.getOrNull()
    if (access != null && access.profile.protocol == AdvancedImageProtocol.COMFYUI) {
        ComfyProfileEditorScreen(id, access.profile.name, access.profile.baseUrl, access.apiKey,
            ImageProfileTemplate.COMFY.requestPath, access.profile.workflow, false, busy, onBack, status,
            { key, name, url, secret, graph -> vm.saveComfy(key, name, url, secret, graph, saved) })
        return
    }
    if (access != null) {
        ImageProfileEditorScaffold(access, busy, testing, onBack,
            onSave = { name, url, path, secret, wire, ratio ->
                vm.save(access.profile.protocol, id, name, url, secret, wire, ratio, path, saved)
            },
            onTest = { name, url, path, secret, wire, ratio ->
                vm.testDraft(access.profile.protocol, id, name, url, path, secret, wire, ratio)
            })
        return
    }
    SettingsPage(title = "", onBack = onBack, contentScrollable = false) {
        when {
            entry == null -> CenteredLoadingIndicator(modifier = Modifier.fillMaxSize())
            entry?.isFailure == true -> EmptyStateHint(
                text = "无法读取图片配置，请返回后重试",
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
private fun ImageProfileEditorScaffold(
    access: AdvancedImageAccess,
    busy: Boolean,
    testing: Boolean,
    onBack: () -> Unit,
    onSave: (String, String, String, String, String, String) -> Unit,
    onTest: (String, String, String, String, String, String) -> Unit,
) {
    val profile = access.profile
    val template = ImageProfileTemplate.forProtocol(profile.protocol)
    val key = profile.id
    var name by rememberSaveable(key) { mutableStateOf(profile.name) }
    var url by rememberSaveable(key) { mutableStateOf(profile.baseUrl) }
    var path by rememberSaveable(key) { mutableStateOf(profile.effectivePath()) }
    var secret by remember(key) { mutableStateOf(access.apiKey) }
    var wire by rememberSaveable(key) { mutableStateOf(profile.wireId) }
    var ratio by rememberSaveable(key) { mutableStateOf(profile.aspectRatio) }

    SettingsPage(
        title = profile.name,
        onBack = onBack,
        topBarActions = {
            MioTextButton(enabled = !busy, onClick = { onTest(name, url, path, secret, wire, ratio) }) {
                Text(if (testing) "测试中…" else "测试")
            }
            MioTextButton(enabled = !busy && name.isNotBlank(), onClick = { onSave(name, url, path, secret, wire, ratio) }) {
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
        )
    }
}

@Composable
private fun ProfileForm(
    template: ImageProfileTemplate,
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
    SheetDetailSection("图像参数") {
        EditorTextField("请求模型标识", wire, onWireChange, supportingText = template.hint)
        ProfileChoiceRow("默认宽高比", ratio, template.protocol.formats.keys.map { it to it }, onRatioChange)
    }
}

@Preview
@Composable
private fun ProfileFormPreview() {
    val template = ImageProfileTemplate.OPENAI
    val profile = AdvancedImageProfile("preview", template.initialName, template.addressExample, "", protocol = template.protocol)
    Column {
        ProfileForm(template, profile.name, {}, profile.baseUrl, {}, template.requestPath, {}, "", {}, "", {}, profile.aspectRatio, {})
    }
}
