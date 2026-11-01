package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnvExtension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * M6 工作区拓展的写入逻辑（从 [WorkEnvDetailViewModel] 拆出，守单 .kt 300 行硬门）。
 *
 * 只做「读当前 UI 状态 → 合并四字段 → 更新状态 + 落 meta」；系统权限/SAF 选择器全在 UI 层。
 * 持有的是状态读写缝（而非 VM 本身），便于 JVM 单测直接驱动。
 */
internal class WorkEnvExtensionController(
    private val envId: () -> String,
    private val state: () -> WorkEnvDetailUiState,
    private val update: ((WorkEnvDetailUiState) -> WorkEnvDetailUiState) -> Unit,
    private val repo: WorkEnvRepository,
    private val scope: CoroutineScope,
) {

    /** 载入 meta 里的拓展四字段（系统授权另由 UI 回填）。**必须显式传 id**：VM 首次 load 时
     * `_uiState.envId` 还在异步回填，取 lambda 会拿到空串 → 开关显示关、meta 却是开的（2026-11-01 真机）。 */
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

    /** 系统全文件权限状态回报；撤销即清空拓展（global/子集/原生）。 */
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
