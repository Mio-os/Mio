package com.mine.mio.feature.container

import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.container.component.ContainerImportFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// 工作区详情「文件」动作控制器：目录导航（下钻/面包屑/返回上一级）+ 新建/删除/导入
// + 预览与外部打开事件 + 目录与统计刷新（自 ContainerDetailViewModel 拆出守 300 行门）。
internal class ContainerBrowseController(
    private val fileRepo: ContainerFileRepository,
    private val scope: CoroutineScope,
    private val state: () -> ContainerDetailUiState,
    private val update: ((ContainerDetailUiState) -> ContainerDetailUiState) -> Unit,
    private val isNodeActive: () -> Boolean = { true },
) {
    private var navJob: Job? = null

    // 条目点击：目录下钻（路径与列表同帧切换，配合 Shared Axis X 零闪旧内容）；文本进预览弹层，二进制外部打开。
    fun onEntryClick(entry: ContainerFileEntry) {
        if (entry.isDirectory) {
            navigateTo(entry.relPath)
        } else {
            scope.launch {
                val envId = state().envId
                val text = try {
                    fileRepo.readText(envId, entry.relPath)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "读取工作环境文件失败: envId=$envId, path=${entry.relPath}", e)
                    null
                }
                if (!isNodeActive() || state().envId != envId) return@launch
                if (text == null) {
                    update { it.copy(errorText = R.string.container_read_failed) }
                    return@launch
                }
                if (text.binary) {
                    openBinaryExternally(entry)
                    return@launch
                }
                update {
                    it.copy(
                        preview = ContainerPreview(
                            fileName = entry.name,
                            text = text.text,
                            truncated = text.truncated,
                            totalBytes = text.totalBytes,
                        ),
                    )
                }
            }
        }
    }

    // 面包屑点击：index = -1 回根，否则回第 index 段对应目录。
    fun onBreadcrumbClick(index: Int) {
        val breadcrumb = state().breadcrumb
        val path = if (index < 0) "" else breadcrumb.take(index + 1).joinToString("/")
        navigateTo(path)
    }

    // 返回上一级（文件页左圆 / 系统返回）：容器根无父不动；父 = 面包屑去尾拼接。
    fun onNavigateUp() {
        val current = state()
        if (current.atContainerRoot) return
        val parent = current.breadcrumb.dropLast(1).joinToString("/")
        navigateTo(parent)
    }

    // 原子目录切换：先读出目标目录条目再同帧写入 currentPath + entries，避免转场动画播到一半闪旧列表。
    private fun navigateTo(targetPath: String) {
        navJob?.cancel()
        val envId = state().envId
        navJob = scope.launch {
            val entries = try {
                fileRepo.listDir(envId, targetPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "列目录失败: envId=$envId, path=$targetPath", e)
                null
            }
            if (!isNodeActive() || state().envId != envId) return@launch
            update {
                if (entries == null) {
                    it.copy(currentPath = targetPath, entries = emptyList(), entriesLoaded = true, errorText = R.string.container_list_failed)
                } else {
                    it.copy(currentPath = targetPath, entries = entries, entriesLoaded = true)
                }
            }
        }
    }

    // 新建空文件/目录落位当前目录：失败 = 一次性提示；无论成败重列目录与统计。
    fun onCreateEntry(name: String, isDirectory: Boolean) {
        if (!isNodeActive()) return
        scope.launch {
            val current = state()
            val ok = try {
                fileRepo.createEntry(current.envId, current.currentPath, name, isDirectory)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "新建工作环境条目失败: envId=${current.envId}, path=${current.currentPath}, name=$name", e)
                false
            }
            if (!isNodeActive()) return@launch
            if (!ok) {
                update { it.copy(errorText = R.string.container_create_failed) }
            }
            refreshDir()
            refreshStats()
        }
    }

    fun onDeleteFileRequest(entry: ContainerFileEntry) {
        update { it.copy(deleteFileTarget = entry) }
    }

    fun onDeleteFileConfirm() {
        val target = state().deleteFileTarget ?: return
        update { it.copy(deleteFileTarget = null) }
        if (!isNodeActive()) return
        scope.launch {
            val envId = state().envId
            val deleted = try {
                fileRepo.delete(envId, target.relPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除工作环境条目失败: envId=$envId, path=${target.relPath}", e)
                false
            }
            if (!isNodeActive()) return@launch
            if (!deleted) update { it.copy(errorText = R.string.container_delete_failed) }
            refreshDir()
            refreshStats()
        }
    }

    // SAF 多选导入到当前目录：逐文件落位，结果计数回调给 Screen 发 snackbar。
    fun onImportFiles(files: List<ContainerImportFile>, onResult: (ok: Int, fail: Int) -> Unit) {
        if (!isNodeActive()) return
        scope.launch {
            val current = state()
            var ok = 0
            files.forEach { file ->
                if (!isNodeActive()) return@launch
                val landed = try {
                    fileRepo.importFile(current.envId, current.currentPath, file.name, file.bytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "导入文件失败: envId=${current.envId}, name=${file.name}", e)
                    null
                }
                if (landed != null) ok++
            }
            if (!isNodeActive()) return@launch
            refreshDir()
            refreshStats()
            onResult(ok, files.size - ok)
        }
    }

    // 二进制文件：发布「请外部打开」事件（一次性，消费即清）。
    private fun openBinaryExternally(entry: ContainerFileEntry) = update {
        it.copy(pendingOpenFile = PendingOpenFile(relPath = entry.relPath, displayName = entry.name))
    }

    // 外部打开已消费（Screen 拉起后清位）。
    fun onOpenExternallyConsumed() = update { it.copy(pendingOpenFile = null) }

    // 把待打开文件原样字节导出到 dest（Screen 侧 cacheDir 副本）。
    suspend fun exportForExternalOpen(relPath: String, dest: java.io.File): Boolean = try {
        fileRepo.exportTo(state().envId, relPath, dest)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w(TAG, "导出外部打开文件失败: path=$relPath", e)
        false
    }

    // 刷新当前目录：容器未安装时直接落空列表不误报错误；其他失败落空列表 + 一次性提示。
    suspend fun refreshDir() {
        val current = state()
        val entries = try {
            fileRepo.listDir(current.envId, current.currentPath)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "刷新工作环境目录失败: envId=${current.envId}, path=${current.currentPath}", e)
            null
        }
        if (!isNodeActive() || state().envId != current.envId || state().currentPath != current.currentPath) return
        update {
            if (entries == null) {
                val awaitingContainer = it.capability?.supportsContainer == true && !it.containerReady
                it.copy(
                    entries = emptyList(),
                    entriesLoaded = true,
                    errorText = if (awaitingContainer) null else R.string.container_list_failed,
                )
            } else {
                it.copy(entries = entries, entriesLoaded = true)
            }
        }
    }

    suspend fun refreshStats() {
        val envId = state().envId
        val stats = try {
            fileRepo.stats(envId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "刷新工作环境统计失败: envId=$envId", e)
            null
        } ?: return
        if (!isNodeActive() || state().envId != envId) return
        update { it.copy(stats = stats) }
    }

    private companion object {
        const val TAG = "ContainerBrowse"
    }
}
