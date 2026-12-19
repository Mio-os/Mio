package com.mine.mio.feature.workenv

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvStats
import kotlinx.coroutines.flow.MutableStateFlow

// 详情/绑定册共用的仓库 fakes：记账字段全开供断言，语义对齐真仓库契约。

internal class FakeWorkEnvRepository : WorkEnvRepository {
    override val workEnvs = MutableStateFlow<List<WorkEnv>>(emptyList())
    val stored = mutableMapOf<String, WorkEnv>()
    val renames = mutableListOf<Pair<String, String>>()
    val deletes = mutableListOf<String>()
    override suspend fun getById(id: String): WorkEnv? = stored[id]
    override suspend fun create(name: String): WorkEnv = TODO()
    override suspend fun rename(id: String, name: String) {
        renames += id to name
        stored[id]?.let { stored[id] = it.copy(name = name) } // 对齐真仓库：落库回流，getById 再读是新名
    }

    override suspend fun delete(id: String) {
        deletes += id
        stored.remove(id)
    }
}

// LinuxEnv 仓库 fake：状态流可推、装卸调用全记账。
internal class FakeLinuxEnvRepository : LinuxEnvRepository {
    val statusFlow = MutableStateFlow<Map<String, LinuxEnvStatus>>(emptyMap())
    override val status = statusFlow
    override val defaultContainerUrl = "https://example.invalid/alpine.tar.gz"
    val installCalls = mutableListOf<String>()
    val reinstallCalls = mutableListOf<String>()
    // 重装时携带的链接。
    val reinstallUrls = mutableListOf<String>()
    val uninstallCalls = mutableListOf<String>()
    // 后台受理记账：立即回，安装另跑。
    val startInstallCalls = mutableListOf<String>()
    // 受理时携带的自定义链接（空串 = 内置官方镜像）。
    val startInstallUrls = mutableListOf<String>()
    var startInstallAccepts: Boolean = true
    var installError: String? = null
    val failuresFlow = MutableStateFlow<Map<String, String>>(emptyMap())
    override val installFailures = failuresFlow
    override suspend fun install(envId: String, url: String): String? {
        installCalls += envId
        return installError
    }
    override fun startInstall(envId: String, url: String): Boolean {
        startInstallCalls += envId
        startInstallUrls += url
        return startInstallAccepts
    }
    override fun clearInstallFailure(envId: String) {
        failuresFlow.value = failuresFlow.value - envId
    }
    override suspend fun reinstall(envId: String, url: String): String? {
        reinstallCalls += envId
        reinstallUrls += url
        return null
    }
    override suspend fun uninstall(envId: String): String? {
        uninstallCalls += envId
        return null
    }
    override suspend fun imageInfo(envId: String): RootfsImageInfo? = TODO()
    // 「配置」页两现取口：状态默认未装；路径可注入供断言。
    var containerPathResult: String = ""
    override fun statusOf(envId: String): LinuxEnvStatus =
        statusFlow.value[envId] ?: LinuxEnvStatus.NotInstalled
    override fun containerPath(envId: String): String = containerPathResult
}

internal class FakeWorkEnvFileRepository : WorkEnvFileRepository {
    // 新建条目记账（envId + relDir + name + isDirectory 四元）
    data class CreateCall(val envId: String, val relDir: String, val name: String, val isDirectory: Boolean)
    val listDirCalls = mutableListOf<Pair<String, String>>()
    var onListDir: (suspend (String, String) -> List<WorkEnvFileEntry>?)? = null
    val readTextCalls = mutableListOf<Pair<String, String>>()
    val importCalls = mutableListOf<Triple<String, String, String>>()
    val importFail = mutableSetOf<String>()
    var importError: Throwable? = null
    val createCalls = mutableListOf<CreateCall>()
    val createFail = mutableSetOf<String>()
    var createError: Throwable? = null
    var deleteError: Throwable? = null
    val exportZipCalls = mutableListOf<String>()
    var exportZipBytes: ByteArray? = null
    var readTextResult: WorkEnvFileText? = null
    val cap = WorkEnvCapability(abi = "arm64-v8a", ripgrep = true, toybox = true)
    override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? {
        listDirCalls += envId to relPath
        onListDir?.let { return it(envId, relPath) }
        return emptyList()
    }
    override suspend fun exportTo(envId: String, relPath: String, dest: java.io.File): Boolean = true
    override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? {
        readTextCalls += envId to relPath
        return readTextResult
    }
    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? {
        importCalls += Triple(envId, relDir, name)
        importError?.let { throw it }
        return if (name in importFail) null else "files/$name"
    }
    override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean {
        createCalls += CreateCall(envId, relDir, name, isDirectory)
        createError?.let { throw it }
        return name !in createFail
    }
    override suspend fun delete(envId: String, relPath: String): Boolean {
        deleteError?.let { throw it }
        return true
    }
    // 编辑器保存通道记账（envId + relPath + content + 写回编码）
    val writeCalls = mutableListOf<WriteCall>()
    data class WriteCall(val envId: String, val relPath: String, val content: String, val encodingName: String)
    var writeResult: Boolean = true
    override suspend fun writeText(
        envId: String,
        relPath: String,
        content: String,
        encodingName: String,
    ): Boolean {
        writeCalls += WriteCall(envId, relPath, content, encodingName)
        return writeResult
    }
    override suspend fun exportZip(envId: String): ByteArray? {
        exportZipCalls += envId
        return exportZipBytes
    }
    // M1.5 只读档：默认不提供窗口化源
    override suspend fun openWindowed(
        envId: String,
        relPath: String,
    ): com.mine.mio.core.model.text.WindowedTextSource? = null
    override suspend fun stats(envId: String): WorkEnvStats = WorkEnvStats(0, 0L)
    override suspend fun capabilities(): WorkEnvCapability = cap
}
