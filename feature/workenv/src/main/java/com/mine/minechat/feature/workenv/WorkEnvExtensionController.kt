package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// M6 工作区拓展的写入逻辑：读 UI 状态 → 合并开关 → 更新状态 + 落 meta。
// 只持状态读写缝，便于 JVM 单测直接驱动。
internal class WorkEnvExtensionController(
    private val envId: () -> String,
    private val state: () -> WorkEnvDetailUiState,
    private val update: ((WorkEnvDetailUiState) -> WorkEnvDetailUiState) -> Unit,
    private val repo: WorkEnvRepository,
    private val scope: CoroutineScope,
) {

    // 载入 meta 里的拓展开关；必须显式传 id（首次 load 时 envId 尚未异步回填）。
    fun load(envId: String) {
        if (envId.isBlank()) return
        scope.launch {
            val ext = repo.extension(envId) ?: WorkEnvExtension()
            update {
                it.copy(
                    extensionGlobal = ext.global,
                    extensionNativeShell = ext.nativeShell,
                )
            }
        }
    }

    // 系统全文件权限状态回报；系统权限与用户开关独立。
    fun onPermissionState(granted: Boolean) {
        update { it.copy(allFilesGranted = granted) }
    }

    fun onGlobalChange(enabled: Boolean) {
        write(if (enabled) current().copy(global = true) else WorkEnvExtension())
    }

    fun onNativeShellChange(enabled: Boolean) {
        if (enabled && !state().extensionNativeUsable) {
            update { it.copy(errorText = R.string.workenv_extension_native_blocked) }
            return
        }
        write(current().copy(nativeShell = enabled))
    }

    private fun current(): WorkEnvExtension = state().let {
        WorkEnvExtension(
            global = it.extensionGlobal,
            nativeShell = it.extensionNativeShell,
        )
    }

    private fun write(extension: WorkEnvExtension) {
        update {
            it.copy(
                extensionGlobal = extension.global,
                extensionNativeShell = extension.nativeShell,
            )
        }
        val id = envId()
        if (id.isBlank()) return
        scope.launch { repo.setExtension(id, extension) }
    }
}
