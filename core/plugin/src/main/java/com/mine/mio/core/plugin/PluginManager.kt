package com.mine.mio.core.plugin

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.deleteTreeNoFollow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

// 插件管理器：目录扫描 / staging 安装门 / 启停卸载 / zip 暂存 / 生成区扫描 / 私有配置与 KV。
// 存储 = pluginsDir/<id>/{manifest.json, main.js, skills/} 文件系统即真相；
// 私有数据 = pluginsDir/.data/<id>/{config.json, kv.json}（覆盖升级不丢配置，卸载时清理）。
class PluginManager(
    private val pluginsDir: File,
    private val devEnvsRoot: File? = null,
    private val httpClient: PluginHttpClient = PluginBridges.defaultHttpClient,
    private val hostApiProvider: () -> PluginHostApi? = { null },
    webSocketClient: PluginWebSocketClient = PluginWebSocketHub.defaultClient,
    private val jsEngine: PluginJsEngine? = null,
    private val harnessEventsProvider: () -> com.mine.mio.core.domain.harness.HarnessEventBus? = { null },
) : PluginStore {

    private val json = Json { ignoreUnknownKeys = true }
    val storage: PluginStorage = PluginStorage(File(pluginsDir, DATA_DIR))
    internal val webSocketHub: PluginWebSocketHub = PluginWebSocketHub(webSocketClient)
    private val defaultStagingRoot: File get() = File(pluginsDir.parentFile, "plugin-staging")
    private val trackedStagedDirs: MutableSet<Path> = ConcurrentHashMap.newKeySet()

    @Serializable
    private data class PluginState(
        val enabled: Map<String, Boolean> = emptyMap(),
        val uiEnabled: Map<String, Boolean> = emptyMap(),
    )

    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    override val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    private val _brokenPlugins = MutableStateFlow<List<BrokenPlugin>>(emptyList())
    override val brokenPlugins: StateFlow<List<BrokenPlugin>> = _brokenPlugins.asStateFlow()

    private val _configVersion = MutableStateFlow(0L)
    val configVersion: StateFlow<Long> = _configVersion.asStateFlow()

    init {
        pluginsDir.mkdirs()
        refresh()
    }

    internal fun requireJsEngine(): PluginJsEngine =
        jsEngine ?: throw PluginSandboxException("未配置插件 JS 运行引擎（需注入 AndroidJsSandboxEngine 或 NodeJsSandboxEngine）")

    // 重扫目录并合成启停态（跳过隐藏目录如 .data 与安装临时目录 *.installing）；校验失败记入 brokenPlugins 供显式卸载。
    fun refresh() {
        val state = readState()
        val valid = mutableListOf<InstalledPlugin>()
        val broken = mutableListOf<BrokenPlugin>()
        pluginsDir.listFiles { f ->
            f.isDirectory && !f.name.startsWith(".") && !f.name.endsWith(".installing")
        }?.forEach { dir ->
            try {
                val loaded = AgentPluginLoader.loadFromDir(dir)
                valid += InstalledPlugin(
                    manifest = loaded.manifest,
                    script = loaded.script,
                    enabled = state.enabled[loaded.manifest.id] ?: state.enabled[dir.name] ?: true,
                    dir = dir,
                    skillNames = scanSkillNames(dir),
                    uiEnabled = state.uiEnabled[loaded.manifest.id] ?: state.uiEnabled[dir.name] ?: true,
                )
            } catch (e: PluginException) {
                broken += BrokenPlugin(dir.name, dir, e.message ?: "清单不兼容")
            }
        }
        _plugins.value = valid.sortedBy { it.manifest.name }
        _brokenPlugins.value = broken.sortedBy { it.id }
    }

    // 当前插件工具面（enabled 插件；每次现建——量小，resolveTurn 每步现取口径）。
    fun pluginTools(): List<Tool> {
        val engine = jsEngine ?: return emptyList()
        return _plugins.value
            .filter { it.enabled }
            .flatMap { p ->
                val bridges = bridgesFor(p.manifest)
                p.manifest.tools.map { spec -> PluginTool(p.manifest, spec, p.script, bridges, engine) }
            }
    }

    // 已启用且自带 skills/ 目录的插件列表（供 SkillRepositoryImpl 动态挂载，停用或卸载即刻消失）。
    fun enabledSkillDirs(): List<PluginSkillDir> = _plugins.value
        .filter { it.enabled }
        .mapNotNull { p ->
            val skillsDir = File(p.dir, SKILLS_DIR)
            if (skillsDir.isDirectory) PluginSkillDir(p.manifest.id, p.manifest.name, skillsDir) else null
        }

    override suspend fun configValues(pluginId: String): Map<String, String> =
        storage.configValues(validatePluginId(pluginId))

    override suspend fun setConfigValue(pluginId: String, key: String, value: String) {
        val safeId = validatePluginId(pluginId)
        storage.setConfigValue(safeId, key, value)
        jsEngine?.evict(safeId)
        _configVersion.value = _configVersion.value + 1L
    }

    internal fun bridgesFor(manifest: PluginManifest): Map<String, PluginBridge> =
        PluginBridges.forPlugin(manifest, storage, httpClient, hostApiProvider(), webSocketHub, harnessEventsProvider())

    override suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin =
        stageFromZip(zipBytes, defaultStagingRoot)

    // zip → 暂存目录（.zip/.minepkg 导入第一步）：解压 + zip-slip/zip-bomb/软链守卫 + 顶层平铺 + manifest 预检；授权安装走 installFrom。
    suspend fun stageFromZip(zipBytes: ByteArray, stagingRoot: File): StagedPlugin {
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(stagingRoot.path) || LocalPathSecurity.hasNtfsAdsColon(stagingRoot.path)) {
            throw PluginException("非法的插件暂存根目录：${stagingRoot.path}")
        }
        if (zipBytes.size > MAX_ZIP_BYTES) {
            throw PluginException("插件 ZIP 压缩包超过上限（最大 ${MAX_ZIP_BYTES / (1024 * 1024)} MiB）")
        }
        val stagingDir = File(stagingRoot, "stage-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(8)}")
        stagingDir.mkdirs()
        try {
            val stageCanon = stagingDir.canonicalFile
            var entryCount = 0
            var totalBytes = 0L
            val buf = ByteArray(16 * 1024)
            ZipInputStream(zipBytes.inputStream()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    entryCount++
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        throw PluginException("插件 ZIP 条目数过多（>$MAX_ZIP_ENTRIES），疑似 ZIP 炸弹，已拒装")
                    }
                    val cleanName = entry.name.replace('\\', '/')
                    if (cleanName.startsWith("/") || cleanName.contains('\u0000') ||
                        cleanName.split('/').any { it == ".." }
                    ) {
                        throw PluginException("zip 条目越界（疑似 zip-slip）：${entry.name}")
                    }
                    val target = File(stageCanon, cleanName)
                    val targetCanon = target.canonicalFile
                    if (targetCanon != stageCanon && !targetCanon.path.startsWith(stageCanon.path + File.separator)) {
                        throw PluginException("zip 条目越界（疑似 zip-slip）：${entry.name}")
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        var entryBytes = 0L
                        target.outputStream().use { out ->
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                entryBytes += n
                                totalBytes += n
                                if (entryBytes > MAX_ZIP_ENTRY_BYTES || totalBytes > MAX_ZIP_TOTAL_BYTES) {
                                    throw PluginException("插件 ZIP 解压体积超过安全上限，疑似 ZIP 炸弹，已拒装")
                                }
                                out.write(buf, 0, n)
                            }
                        }
                        if (java.nio.file.Files.isSymbolicLink(target.toPath())) {
                            throw PluginException("插件包禁止包含符号链接：${entry.name}")
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            AgentPluginLoader.normalizeExtractedDir(stagingDir)
        } catch (e: PluginException) {
            deleteTreeNoFollow(stagingDir)
            throw e
        } catch (e: Throwable) {
            deleteTreeNoFollow(stagingDir)
            throw PluginException("解压插件 ZIP 失败：${e.message ?: e.javaClass.simpleName}")
        }
        val manifest = try {
            precheck(stagingDir)
        } catch (e: PluginException) {
            deleteTreeNoFollow(stagingDir)
            throw e
        }
        runCatching { stagingDir.toPath().toRealPath() }.getOrNull()?.let { trackedStagedDirs.add(it) }
        return StagedPlugin(
            manifest = manifest,
            stagingDir = stagingDir,
            skillNames = scanSkillNames(stagingDir),
            risk = PluginRiskClassifier.classify(manifest),
        )
    }

    override fun cancelStaged(staged: StagedPlugin) {
        if (staged.keepSource) return
        val rawPath = staged.stagingDir.path
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(rawPath) || LocalPathSecurity.hasNtfsAdsColon(rawPath)) return
        val real = runCatching { staged.stagingDir.toPath().toRealPath() }.getOrNull() ?: return
        if (isControlledStagingDir(real)) {
            deleteTreeNoFollow(real.toFile())
            trackedStagedDirs.remove(real)
        }
    }

    // 授权安装（D6 安装门后的落地）：路径安全门 → 预检 → 高危权限二次确认门 → 原子换位 → 重扫。
    // existingToolNames = 现役工具名；同名插件覆盖升级时自动排除旧版本自身的工具名，但仍拦截与其他工具撞名。
    override suspend fun installFrom(
        stagingDir: File,
        existingToolNames: Set<String>,
        removeSource: Boolean,
        confirmHighRisk: Boolean,
    ): PluginManifest {
        val stagingReal = validateStagingSourceDir(stagingDir, removeSource)
        val manifest = precheck(stagingReal.toFile())
        validatePluginId(manifest.id)
        enforceHighRiskGate(manifest, confirmHighRisk)
        val ownOldTools = _plugins.value.firstOrNull { it.manifest.id == manifest.id }
            ?.manifest?.tools?.map { it.name }?.toSet().orEmpty()
        val incoming = manifest.tools.map { it.name }.toSet()
        val clash = incoming.intersect(existingToolNames - ownOldTools)
        if (clash.isNotEmpty()) throw PluginException("工具名与现役工具撞名，拒装：${clash.joinToString()}")
        val rootReal = pluginsDir.toPath().toRealPath()
        val targetPath = rootReal.resolve(manifest.id).normalize()
        val tmpPath = rootReal.resolve("${manifest.id}.installing").normalize()
        if (targetPath.parent != rootReal || tmpPath.parent != rootReal) {
            throw PluginException("插件安装目录越界：${manifest.id}")
        }
        val target = targetPath.toFile()
        val tmp = tmpPath.toFile()
        val backup = rootReal.resolve("${manifest.id}.backup-${java.util.UUID.randomUUID()}").normalize().toFile()
        deleteTreeNoFollow(tmp)
        try {
            copyDirRejectingSymlinks(stagingReal.toFile(), tmp)
        } catch (e: Throwable) {
            deleteTreeNoFollow(tmp)
            throw e
        }
        val hadPrev = Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)
        if (hadPrev && !target.renameTo(backup)) {
            deleteTreeNoFollow(tmp)
            throw PluginException("安装落地失败（无法备份旧版 ${target.name}）")
        }
        if (!tmp.renameTo(target)) {
            if (hadPrev) backup.renameTo(target)
            deleteTreeNoFollow(tmp)
            throw PluginException("安装落地失败（无法写入 ${target.name}）")
        }
        if (hadPrev) deleteTreeNoFollow(backup)
        if (removeSource && isControlledStagingDir(stagingReal)) {
            deleteTreeNoFollow(stagingReal.toFile())
            trackedStagedDirs.remove(stagingReal)
        }
        jsEngine?.evict(manifest.id)
        refresh()
        return manifest
    }

    private fun validateStagingSourceDir(stagingDir: File, removeSource: Boolean): Path {
        val rawPath = stagingDir.path
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(rawPath) || LocalPathSecurity.hasNtfsAdsColon(rawPath)) {
            throw PluginException("非法的插件源目录路径：$rawPath")
        }
        val stagingPath = runCatching { stagingDir.toPath() }.getOrElse {
            throw PluginException("非法的插件源目录路径：$rawPath")
        }
        if (LocalPathSecurity.hasUncPathRoot(stagingPath) || LocalPathSecurity.hasNtfsAdsColon(stagingPath)) {
            throw PluginException("非法的插件源目录路径：$rawPath")
        }
        val sourceAttrs = runCatching {
            Files.readAttributes(stagingPath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrElse {
            throw PluginException("插件源目录不存在或不可访问：${stagingDir.name}")
        }
        if (sourceAttrs.isSymbolicLink || sourceAttrs.isOther || Files.isSymbolicLink(stagingPath)) {
            throw PluginException("插件源目录禁止为符号链接或挂载点：${stagingDir.name}")
        }
        val stagingReal = runCatching { stagingPath.toRealPath() }.getOrElse {
            throw PluginException("插件源目录不存在或不可访问：${stagingDir.name}")
        }
        if (LocalPathSecurity.hasNtfsAdsColon(stagingReal)) {
            throw PluginException("非法的插件源目录路径：$rawPath")
        }
        if (removeSource && !isControlledStagingDir(stagingReal)) {
            throw PluginException("安全拦截：禁止删除受控暂存目录之外的源目录（removeSource=true）")
        }
        return stagingReal
    }

    private fun isControlledStagingDir(realDir: Path): Boolean {
        if (realDir in trackedStagedDirs) return true
        val rootReal = runCatching { defaultStagingRoot.toPath().toRealPath() }.getOrNull() ?: return false
        return realDir.startsWith(rootReal) && realDir != rootReal
    }

    // 生成区扫描：各工作环境 /workspace（= envs/<id>/files）根与其一级子目录里符合插件规范的目录。
    override suspend fun scanDevPlugins(): List<DevPlugin> {
        val envsRoot = devEnvsRoot ?: return emptyList()
        return envsRoot.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedBy { it.name }
            .flatMap { envDir ->
                val envName = readEnvName(envDir)
                val workspace = File(envDir, "files")
                candidateDirs(workspace).mapNotNull { dir ->
                    runCatching { AgentPluginLoader.loadFromDir(dir) }.getOrNull()?.let { loaded ->
                        DevPlugin(
                            manifest = loaded.manifest,
                            dir = dir,
                            envName = envName,
                            skillNames = scanSkillNames(dir),
                        )
                    }
                }
            }
    }

    private fun candidateDirs(workspace: File): List<File> {
        if (!workspace.isDirectory) return emptyList()
        val dirs = buildList {
            if (looksLikePlugin(workspace)) add(workspace)
            workspace.listFiles { f -> f.isDirectory && looksLikePlugin(f) }?.let(::addAll)
        }
        return dirs.filter { runCatching { AgentPluginLoader.loadFromDir(it) }.isSuccess }
    }

    private fun looksLikePlugin(dir: File) = AgentPluginLoader.looksLikePlugin(dir)

    private fun scanSkillNames(pluginDir: File): List<String> =
        File(pluginDir, SKILLS_DIR).takeIf { it.isDirectory }?.listFiles().orEmpty()
            .sortedBy { it.name.lowercase() }
            .mapNotNull { e ->
                when {
                    e.isDirectory && File(e, "SKILL.md").isFile -> e.name
                    e.isFile && e.name.endsWith(".md") -> e.nameWithoutExtension
                    else -> null
                }
            }

    private fun readEnvName(envDir: File): String = runCatching {
        val meta = File(envDir, "meta.json").takeIf { it.isFile } ?: return envDir.name
        val text = meta.inputStream().use {
            String(com.mine.mio.core.model.readStreamBounded(it, 1024 * 1024, "工作环境元数据"), Charsets.UTF_8)
        }
        (json.parseToJsonElement(text) as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }
    }.getOrNull() ?: envDir.name

    // 预检：清单解析校验（兼容 Agent Plugins 1.0.0 与历史 manifest.json）+ JS 语法与函数在场干跑。
    private suspend fun precheck(dir: File): PluginManifest {
        val loaded = AgentPluginLoader.loadFromDir(dir)
        val manifest = loaded.manifest
        manifest.ui?.let { ui -> verifyUiEntryExists(dir, ui.entry) }
        val script = loaded.script
        val runtimeHooks = manifest.runtime?.let { rt ->
            listOfNotNull(
                rt.onStart?.takeIf { it.isNotBlank() },
                rt.onPoll?.takeIf { it.isNotBlank() },
                rt.onEvent?.takeIf { it.isNotBlank() },
            ).map { it to false }
        }.orEmpty()
        val agentHooks = manifest.hooks.map { it.handler to false }
        val commandHandlers = manifest.commands.map { it.handler to false }
        val requiredFunctions = manifest.tools.map { it.name to true } + runtimeHooks + agentHooks + commandHandlers
        if (script.isNotEmpty() || requiredFunctions.isNotEmpty()) {
            val engine = jsEngine
            if (engine != null) {
                engine.precheck(script, manifest.id, requiredFunctions)
            } else {
                PluginStaticScriptChecker.precheck(script, requiredFunctions)
            }
        }
        return manifest
    }

    override suspend fun uninstall(id: String) {
        val safeId = validatePluginId(id)
        jsEngine?.evict(safeId)
        webSocketHub.closeAllForPlugin(safeId)
        val rootReal = pluginsDir.toPath().toRealPath()
        val targetPath = rootReal.resolve(safeId).normalize()
        if (targetPath.parent != rootReal) throw PluginException("非法插件目录：$id")
        if (Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)) {
            val attrs = runCatching {
                Files.readAttributes(targetPath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            }.getOrNull()
            if (attrs != null && (attrs.isSymbolicLink || attrs.isOther)) {
                Files.deleteIfExists(targetPath)
            } else if (attrs != null && attrs.isDirectory) {
                val targetReal = runCatching { targetPath.toRealPath() }.getOrNull()
                if (targetReal != null && targetReal.startsWith(rootReal) && targetReal != rootReal) {
                    deleteTreeNoFollow(targetReal.toFile())
                }
            }
        }
        storage.deletePluginData(safeId)
        mutateState { it.copy(enabled = it.enabled - safeId, uiEnabled = it.uiEnabled - safeId) }
        refresh()
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        val safeId = validatePluginId(id)
        if (!enabled) {
            jsEngine?.evict(safeId)
            webSocketHub.closeAllForPlugin(safeId)
        }
        mutateState { it.copy(enabled = it.enabled + (safeId to enabled)) }
        refresh()
    }

    // 纯 JVM Slash 命令契约（P1-4）：列出已启用插件声明的 /command 并在常驻沙箱中调度执行。
    data class RegisteredPluginCommand(
        val pluginId: String,
        val pluginName: String,
        val spec: PluginCommandSpec,
    )

    fun listCommands(): List<RegisteredPluginCommand> = _plugins.value
        .filter { it.enabled && it.manifest.commands.isNotEmpty() }
        .flatMap { p -> p.manifest.commands.map { RegisteredPluginCommand(p.manifest.id, p.manifest.name, it) } }

    suspend fun invokeCommand(commandName: String, args: String = "", sessionId: String? = null): String? {
        val normalized = commandName.trim().removePrefix("/")
        val hit = _plugins.value.firstNotNullOfOrNull { p ->
            if (!p.enabled) null
            else p.manifest.commands.firstOrNull { it.name == normalized }?.let { p to it }
        } ?: return null
        val (plugin, cmd) = hit
        val engine = requireJsEngine()
        val bridges = bridgesFor(plugin.manifest)
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("command", kotlinx.serialization.json.JsonPrimitive(cmd.name))
            put("args", kotlinx.serialization.json.JsonPrimitive(args))
            sessionId?.let { put("sessionId", kotlinx.serialization.json.JsonPrimitive(it)) }
        }.toString()
        val payloadLiteral = PluginJsEngine.jsStringLiteral(payload)
        val key = PluginSandboxKey(
            pluginId = plugin.manifest.id,
            scriptFingerprint = plugin.script.hashCode().toString() + ":" + plugin.script.length,
            bridgesFingerprint = bridges.keys.sorted().joinToString(","),
        )
        return engine.executePooled(
            key = key,
            script = plugin.script,
            scriptName = "${plugin.manifest.id}/cmd/${cmd.handler}.js",
            bridges = bridges,
            preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
            entryExpression = "Promise.resolve(${cmd.handler}(JSON.parse($payloadLiteral))).then(function(__r){ return (__r === undefined || __r === null) ? null : String(__r); })",
            timeoutMs = PluginJsEngine.DEFAULT_TIMEOUT_MS,
        )
    }

    override suspend fun setUiEnabled(id: String, enabled: Boolean) {
        val safeId = validatePluginId(id)
        mutateState { it.copy(uiEnabled = it.uiEnabled + (safeId to enabled)) }
        refresh()
    }

    override fun resolveUiAsset(pluginId: String, relativePath: String): File? {
        if (runCatching { validatePluginId(pluginId) }.isFailure) return null
        return resolvePluginUiAsset(_plugins.value.firstOrNull { it.manifest.id == pluginId }, relativePath)
    }

    override suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): kotlinx.serialization.json.JsonElement {
        val safeId = validatePluginId(pluginId)
        return invokePluginUiAction(this, _plugins.value.firstOrNull { it.manifest.id == safeId }, fn, args)
    }

    private fun copyDirRejectingSymlinks(source: File, dest: File) {
        val sourcePath = source.toPath()
        val sourceAttrs = Files.readAttributes(sourcePath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (sourceAttrs.isSymbolicLink || sourceAttrs.isOther || Files.isSymbolicLink(sourcePath)) {
            throw PluginException("插件源目录禁止为符号链接或挂载点：${source.name}")
        }
        val sourceReal = sourcePath.toRealPath()
        val destPath = dest.toPath()
        Files.walkFileTree(
            sourcePath,
            EnumSet.noneOf(FileVisitOption::class.java),
            Int.MAX_VALUE,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink || attrs.isOther || Files.isSymbolicLink(dir) ||
                        !dir.toRealPath().startsWith(sourceReal)
                    ) {
                        throw PluginException("插件目录禁止包含符号链接或挂载点：${sourcePath.relativize(dir)}")
                    }
                    Files.createDirectories(destPath.resolve(sourcePath.relativize(dir)))
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink || attrs.isOther || Files.isSymbolicLink(file) ||
                        !file.toRealPath().startsWith(sourceReal)
                    ) {
                        throw PluginException("插件目录禁止包含符号链接或挂载点：${sourcePath.relativize(file)}")
                    }
                    if (!attrs.isRegularFile) {
                        throw PluginException("插件目录包含不支持的特殊文件：${sourcePath.relativize(file)}")
                    }
                    val targetFile = destPath.resolve(sourcePath.relativize(file))
                    targetFile.parent?.let(Files::createDirectories)
                    Files.copy(file, targetFile, StandardCopyOption.REPLACE_EXISTING)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    throw PluginException("复制插件文件失败（${sourcePath.relativize(file)}）：${exc.message ?: exc.javaClass.simpleName}")
                }
            },
        )
    }

    private fun readState(): PluginState = try {
        val f = File(pluginsDir, STATE_FILE)
        if (f.isFile) {
            val raw = f.inputStream().use {
                String(com.mine.mio.core.model.readStreamBounded(it, 4 * 1024 * 1024, "插件状态文件"), Charsets.UTF_8)
            }
            json.decodeFromString<PluginState>(raw)
        } else {
            PluginState()
        }
    } catch (_: Throwable) {
        PluginState()
    }

    private fun mutateState(block: (PluginState) -> PluginState) {
        val next = block(readState())
        val target = File(pluginsDir, STATE_FILE)
        val tmp = File(pluginsDir, "$STATE_FILE.tmp-${java.util.UUID.randomUUID()}")
        try {
            tmp.writeText(json.encodeToString(PluginState.serializer(), next))
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    companion object {
        internal fun enforceHighRiskGate(manifest: PluginManifest, confirmHighRisk: Boolean): PluginRiskReport {
            val risk = PluginRiskClassifier.classify(manifest)
            if (risk.requiresSecondConfirm && !confirmHighRisk) {
                throw PluginException(
                    "插件「${manifest.name}」包含高敏风险项（${risk.highRiskReasons.joinToString("；")}），必须经用户二次确认（confirmHighRisk=true）后才允许安装",
                )
            }
            return risk
        }

        const val MANIFEST_FILE = "manifest.json"
        const val SCRIPT_FILE = "main.js"
        const val STATE_FILE = "state.json"
        const val SKILLS_DIR = "skills"
        const val DATA_DIR = ".data"
        const val MAX_ZIP_BYTES = 32 * 1024 * 1024
        const val MAX_ZIP_ENTRIES = 1_000
        const val MAX_ZIP_ENTRY_BYTES = 16L * 1024 * 1024
        const val MAX_ZIP_TOTAL_BYTES = 64L * 1024 * 1024
    }
}
