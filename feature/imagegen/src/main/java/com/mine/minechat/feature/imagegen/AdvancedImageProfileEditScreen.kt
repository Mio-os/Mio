package com.mine.minechat.feature.imagegen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import kotlinx.serialization.Serializable
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

@Serializable
data class ImageProfileEditRoute(val id: String? = null) : NavKey

@Composable
fun AdvancedImageProfileEditScreen(id: String?, onBack: () -> Unit, vm: AdvancedImageProfilesViewModel = koinViewModel()) {
    val rows by vm.profiles.collectAsStateWithLifecycle(null)
    val connections by vm.connections.collectAsStateWithLifecycle(emptyList())
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    SettingsPage(title = "高级图片配置", onBack = onBack) {
        val profile = rows?.find { it.id == id }
        when {
            rows == null -> Text("正在读取配置…")
            id != null && profile == null -> Text("该配置已删除")
            else -> ProfileForm(profile, connections, busy, save = { key, name, provider, wire, ratio ->
                vm.save(key, name, provider, wire, ratio, onBack)
            }, delete = { vm.delete(it, onBack) }, test = vm::test)
        }
        status?.let { Text(it) }
    }
}

@Composable
private fun ProfileForm(profile: AdvancedImageProfile?, connections: List<Provider>, busy: Boolean,
    save: (String, String, String, String, String) -> Unit, delete: (String) -> Unit, test: (String) -> Unit) {
    val key = rememberSaveable(profile?.id) { profile?.id ?: UUID.randomUUID().toString() }
    var name by rememberSaveable(key) { mutableStateOf(profile?.name.orEmpty()) }
    var wire by rememberSaveable(key) { mutableStateOf(profile?.wireId.orEmpty()) }
    var connection by rememberSaveable(key) { mutableStateOf(profile?.providerId.orEmpty()) }
    var ratio by rememberSaveable(key) { mutableStateOf(profile?.aspectRatio ?: "1:1") }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    EditorTextField(label = "配置名称", value = name, onValueChange = { name = it })
    Text("协议：Gemini 原生图片 · 选择共享连接，不导入通用模型")
    ProfileChoice(connections.find { it.id == connection }?.name ?: "选择 Gemini 连接", connections.map { it.id to it.name }) { connection = it }
    if (connections.isEmpty()) Text("先在通用模型页创建并启用 Google 连接，无需创建 IMAGE 模型。")
    EditorTextField(label = "请求模型标识", value = wire, onValueChange = { wire = it })
    ProfileChoice("宽高比：$ratio", AdvancedImageProfile.ratios.map { it to it }) { ratio = it }
    Button(enabled = !busy && name.isNotBlank() && wire.isNotBlank() && connections.any { it.id == connection },
        onClick = { save(key, name, connection, wire, ratio) }) { Text("保存") }
    if (profile != null) {
        TextButton(enabled = !busy, onClick = { test(key) }) { Text("测试已保存配置（会调用服务，不入库）") }
        TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("删除高级配置") }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("删除此高级配置？") },
        text = { Text("已有绑定将失效，不影响简单模型和已生成图片。") },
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
private fun ProfileFormPreview() = Column { ProfileForm(null, emptyList(), false, { _, _, _, _, _ -> }, {}, {}) }
