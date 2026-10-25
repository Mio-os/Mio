package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.LinuxEnvRepository
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.AddContainerResult
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 详情/绑定册共用的仓库 fakes（M3 拆出守 300 硬门）：记账字段全开供断言，
 * 语义对齐真仓库契约——落库回流、失败态 = 可读文本/空值绝不抛。
 */

internal class FakeWorkEnvRepository : WorkEnvRepository {
    override val workEnvs = MutableStateFlow<List<WorkEnv>>(emptyList())
    val stored = mutableMapOf<String, WorkEnv>()
    val renames = mutableListOf<Pair<String, String>>()
    val deletes = mutableListOf<String>()
    val rootfsIds = mutableMapOf<String, String>()
    val setRootfsCalls = mutableListOf<Pair<String, String>>()
    override suspend fun getById(id: String): WorkEnv? = stored[id]
    override suspend fun create(name: String): WorkEnv = TODO()
    override suspend fun rename(id: String, name: String) {
        renames += id to name
        stored[id]?.let { stored[id] = it.copy(name = name) } // 对齐真仓库：落库回流，getById 再读是新名
    }
    override suspend fun setRootfsId(id: String, rootfsId: String) {
        setRootfsCalls += id to rootfsId
        rootfsIds[id] = rootfsId
    }
    override suspend fun getRootfsId(id: String): String? = rootfsIds[id]
    override suspend fun delete(id: String) {
        deletes += id
        stored.remove(id)
    }
}

/** LinuxEnv 仓库 fake：containers 流可推、装卸调用全记账（VM 只消费流，不问状态机）。 */
internal class FakeLinuxEnvRepository : LinuxEnvRepository {
    val containersFlow = MutableStateFlow<List<ContainerState>>(emptyList())
    override val containers = containersFlow
    override val defaultContainerUrl = "https://example.invalid/alpine.tar.gz"
    val installCalls = mutableListOf<String>()
    val reinstallCalls = mutableListOf<String>()
    val uninstallCalls = mutableListOf<String>()
    val removeCalls = mutableListOf<String>()
    val addCalls = mutableListOf<Pair<String, String>>()
    /** 后台受理（添加一条龙）：记账，不阻塞（与真仓库同语义——立即回，安装另跑）。 */
    val startInstallCalls = mutableListOf<String>()
    var startInstallAccepts: Boolean = true
    var addResult: AddContainerResult = AddContainerResult()
    var installError: String? = null
    val failuresFlow = MutableStateFlow<Map<String, String>>(emptyMap())
    override val installFailures = failuresFlow
    /** 后台安装是否「立即返回但永不完成」——用于断言确认后弹窗立刻关（不等安装）。 */
    var addContainerGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun addContainer(url: String, sha256: String): AddContainerResult {
        addCalls += url to sha256
        addContainerGate?.await()
        return addResult
    }
    override suspend fun install(imageId: String): String? {
        installCalls += imageId
        return installError
    }
    override fun startInstall(imageId: String): Boolean {
        startInstallCalls += imageId
        return startInstallAccepts
    }
    override fun clearInstallFailure(imageId: String) {
        failuresFlow.value = failuresFlow.value - imageId
    }
    override suspend fun reinstall(imageId: String): String? {
        reinstallCalls += imageId
        return null
    }
    override suspend fun uninstall(imageId: String): String? {
        uninstallCalls += imageId
        return null
    }
    override suspend fun removeContainer(imageId: String): String? {
        removeCalls += imageId
        return null
    }
    override suspend fun imageInfo(imageId: String): RootfsImageInfo? = TODO()
}

internal class FakeWorkEnvFileRepository : WorkEnvFileRepository {
    val listDirCalls = mutableListOf<Pair<String, String>>()
    val readTextCalls = mutableListOf<Pair<String, String>>()
    val importCalls = mutableListOf<Triple<String, String, String>>()
    val importFail = mutableSetOf<String>()
    val exportZipCalls = mutableListOf<String>()
    var exportZipBytes: ByteArray? = null
    var readTextResult: WorkEnvFileText? = null
    val cap = WorkEnvCapability(abi = "arm64-v8a", ripgrep = true, busybox = true, jq = true, toybox = true)
    override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? {
        listDirCalls += envId to relPath
        return emptyList()
    }
    override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? {
        readTextCalls += envId to relPath
        return readTextResult
    }
    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? {
        importCalls += Triple(envId, relDir, name)
        return if (name in importFail) null else "files/$name"
    }
    override suspend fun delete(envId: String, relPath: String): Boolean = TODO()
    override suspend fun exportZip(envId: String): ByteArray? {
        exportZipCalls += envId
        return exportZipBytes
    }
    override suspend fun stats(envId: String): WorkEnvStats = WorkEnvStats(0, 0L)
    override suspend fun capabilities(): WorkEnvCapability = cap
}
