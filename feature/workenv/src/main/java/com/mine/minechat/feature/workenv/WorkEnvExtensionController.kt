package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// M6 工作区拓展的写入逻辑：读 UI 状态 → 合并四字段 → 更新状态 + 落 meta。
// 只持状态读写缝，便于 JVM 单测直接驱动。
internal class WorkEnvExtensionController(
    private val envId: () -> String,
    private val state: () -> WorkEnvDetailUiState,
    private val update: ((WorkEnvDetailUiState) -> WorkEnvDetailUiState) -> Unit,
    private val repo: WorkEnvRepository,
    private val scope: CoroutineScope,
) {

    // 载入 meta 里的拓展四字段；必须显式传 id（首次 load 时 envId 尚未异步回填）。
    fun load(envId: String) {
        if (envId.isBlank()) return
        scope.launch {
            val ext = repo.extension(envId) ?: WorkEnvExtension()
            update {
                it.copy(
                    extensionGlobal = ext.global,
                    extensionNativeShell = ext.nativeShell,
                    extensionPath = ext.path,
                    extensionTreeUri = ext.treeUri,
                )
            }
        }
    }

    // 系统全文件权限状态回报；撤销即清空拓展。
    fun onPermissionState(granted: Boolean) {
        update { it.copy(allFilesGranted = granted) }
        if (!granted && state().extensionGlobal) write(WorkEnvExtension())
    }

    fun onGlobalChange(enabled: Boolean) {
        if (enabled && !state().allFilesGranted) {
            update { it.copy(errorText = R.string.workenv_extension_need_global) }
            return
        }
        write(if (enabled) current().copy(global = true) else WorkEnvExtension())
    }

    fun onNativeShellChange(enabled: Boolean) {
        if (enabled && !state().extensionNativeUsable) {
            update { it.copy(errorText = R.string.workenv_extension_native_blocked) }
            return
        }
        write(current().copy(nativeShell = enabled))
    }

    fun onDirectoryPicked(treeUri: String, path: String?) {
        if (!state().extensionGlobal || !state().allFilesGranted) {
            update { it.copy(errorText = R.string.workenv_extension_need_global) }
            return
        }
        if (path.isNullOrBlank()) {
            update { it.copy(errorText = R.string.workenv_extension_path_failed) }
            return
        }
        write(current().copy(treeUri = treeUri, path = path, nativeShell = false))
    }

    fun onDirectoryClear() {
        write(current().copy(treeUri = "", path = ""))
    }

    private fun current(): WorkEnvExtension = state().let {
        WorkEnvExtension(
            global = it.extensionGlobal,
            nativeShell = it.extensionNativeShell,
            treeUri = it.extensionTreeUri,
            path = it.extensionPath,
        )
    }

    private fun write(extension: WorkEnvExtension) {
        update {
            it.copy(
                extensionGlobal = extension.global,
                extensionNativeShell = extension.nativeShell,
                extensionTreeUri = extension.treeUri,
                extensionPath = extension.path,
            )
        }
        val id = envId()
        if (id.isBlank()) return
        scope.launch { repo.setExtension(id, extension) }
    }
}
