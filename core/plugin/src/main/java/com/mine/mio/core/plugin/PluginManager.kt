package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.Tool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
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
            val manifestFile = File(dir, MANIFEST_FILE)
            val scriptFile = File(dir, SCRIPT_FILE)
            if (!manifestFile.exists() || !scriptFile.exists()) {
                broken += BrokenPlugin(dir.name, dir, "缺少 manifest.json 或 main.js")
                return@forEach
            }
            try {
                valid += InstalledPlugin(
                    manifest = PluginManifestParser.parse(manifestFile.readText()),
                    script = scriptFile.readText(),
                    enabled = state.enabled[dir.name] ?: true,
                    dir = dir,
                    skillNames = scanSkillNames(dir),
                    uiEnabled = state.uiEnabled[dir.name] ?: true,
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

    override suspend fun configValues(pluginId: String): Map<String, String> = storage.configValues(pluginId)

    override suspend fun setConfigValue(pluginId: String, key: String, value: String) {
        storage.setConfigValue(pluginId, key, value)
        jsEngine?.evict(pluginId)
        _configVersion.value = _configVersion.value + 1L
    }

    internal fun bridgesFor(manifest: PluginManifest): Map<String, PluginBridge> =
        PluginBridges.forPlugin(manifest, storage, httpClient, hostApiProvider(), webSocketHub, harnessEventsProvider())

    override suspend fun stageFromZip(zipBytes: ByteArray): StagedPlugin =
        stageFromZip(zipBytes, File(pluginsDir.parentFile, "plugin-staging"))

    // zip → 暂存目录（.zip/.minepkg 导入第一步）：解压 + zip-slip 守卫 + manifest 预检；授权安装走 installFrom。
    suspend fun stageFromZip(zipBytes: ByteArray, stagingRoot: File): StagedPlugin {
        val stagingDir = File(stagingRoot, "stage-${System.currentTimeMillis()}")
        stagingDir.mkdirs()
        try {
            ZipInputStream(zipBytes.inputStream()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val target = File(stagingDir, entry.name)
                    if (!target.canonicalPath.startsWith(stagingDir.canonicalPath + File.separator)) {
                        throw PluginException("zip 条目越界（疑似 zip-slip）：${entry.name}")
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } catch (e: PluginException) {
            stagingDir.deleteRecursively()
            throw e
        }
        val manifest = try {
            precheck(stagingDir)
        } catch (e: PluginException) {
            stagingDir.deleteRecursively()
            throw e
        }
        return StagedPlugin(manifest, stagingDir, skillNames = scanSkillNames(stagingDir))
    }

    // 授权安装（D6 安装门后的落地）：预检 → 原子换位 → 重扫。
    // existingToolNames = 现役工具名；同名插件覆盖升级时自动排除旧版本自身的工具名，但仍拦截与其他工具撞名。
    override suspend fun installFrom(
        stagingDir: File,
        existingToolNames: Set<String>,
        removeSource: Boolean,
        confirmHighRisk: Boolean,
    ): PluginManifest {
        val manifest = precheck(stagingDir)
        val ownOldTools = _plugins.value.firstOrNull { it.manifest.id == manifest.id }
            ?.manifest?.tools?.map { it.name }?.toSet().orEmpty()
        val incoming = manifest.tools.map { it.name }.toSet()
        val clash = incoming.intersect(existingToolNames - ownOldTools)
        if (clash.isNotEmpty()) throw PluginException("工具名与现役工具撞名，拒装：${clash.joinToString()}")
        val target = File(pluginsDir, manifest.id)
        val tmp = File(pluginsDir, "${manifest.id}.installing")
        tmp.deleteRecursively()
        stagingDir.copyRecursively(tmp)
        target.deleteRecursively()
        if (!tmp.renameTo(target)) {
            tmp.deleteRecursively()
            throw PluginException("安装落地失败（无法写入 ${target.name}）")
        }
        if (removeSource) stagingDir.deleteRecursively()
        jsEngine?.evict(manifest.id)
        refresh()
        return manifest
    }

    // 生成区扫描：各工作环境 /workspace（= envs/<id>/files）根与其一级子目录里「manifest.json + main.js」齐备的目录。
    override suspend fun scanDevPlugins(): List<DevPlugin> {
        val envsRoot = devEnvsRoot ?: return emptyList()
        return envsRoot.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedBy { it.name }
            .flatMap { envDir ->
                val envName = readEnvName(envDir)
                val workspace = File(envDir, "files")
                candidateDirs(workspace).map { dir ->
                    DevPlugin(
                        manifest = PluginManifestParser.parse(File(dir, MANIFEST_FILE).readText()),
                        dir = dir,
                        envName = envName,
                        skillNames = scanSkillNames(dir),
                    )
                }
            }
    }

    private fun candidateDirs(workspace: File): List<File> {
        if (!workspace.isDirectory) return emptyList()
        val dirs = buildList {
            if (looksLikePlugin(workspace)) add(workspace)
            workspace.listFiles { f -> f.isDirectory && looksLikePlugin(f) }?.let(::addAll)
        }
        return dirs.filter { runCatching { PluginManifestParser.parse(File(it, MANIFEST_FILE).readText()) }.isSuccess }
    }

    private fun looksLikePlugin(dir: File) = File(dir, MANIFEST_FILE).isFile && File(dir, SCRIPT_FILE).isFile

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
        (json.parseToJsonElement(meta.readText()) as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }
    }.getOrNull() ?: envDir.name

    // 预检：manifest 解析校验 + main.js 语法与函数在场干跑（生产走真 V8 无桥沙箱；无引擎单测走静态声明检查）。
    private suspend fun precheck(dir: File): PluginManifest {
        val manifestFile = File(dir, MANIFEST_FILE)
        if (!manifestFile.exists()) throw PluginException("缺少 manifest.json")
        val scriptFile = File(dir, SCRIPT_FILE)
        if (!scriptFile.exists()) throw PluginException("缺少 main.js")
        val manifest = PluginManifestParser.parse(manifestFile.readText())
        manifest.ui?.let { ui -> verifyUiEntryExists(dir, ui.entry) }
        val script = scriptFile.readText()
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
        val engine = jsEngine
        if (engine != null) {
            engine.precheck(script, manifest.id, requiredFunctions)
        } else {
            PluginStaticScriptChecker.precheck(script, requiredFunctions)
        }
        return manifest
    }

    override suspend fun uninstall(id: String) {
        jsEngine?.evict(id)
        webSocketHub.closeAllForPlugin(id)
        File(pluginsDir, id).deleteRecursively()
        storage.deletePluginData(id)
        mutateState { it.copy(enabled = it.enabled - id, uiEnabled = it.uiEnabled - id) }
        refresh()
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        if (!enabled) {
            jsEngine?.evict(id)
            webSocketHub.closeAllForPlugin(id)
        }
        mutateState { it.copy(enabled = it.enabled + (id to enabled)) }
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
        mutateState { it.copy(uiEnabled = it.uiEnabled + (id to enabled)) }
        refresh()
    }

    override fun resolveUiAsset(pluginId: String, relativePath: String): File? =
        resolvePluginUiAsset(_plugins.value.firstOrNull { it.manifest.id == pluginId }, relativePath)

    override suspend fun invokeUiAction(pluginId: String, fn: String, args: JsonObject): kotlinx.serialization.json.JsonElement =
        invokePluginUiAction(this, _plugins.value.firstOrNull { it.manifest.id == pluginId }, fn, args)

    private fun readState(): PluginState = try {
        val f = File(pluginsDir, STATE_FILE)
        if (f.exists()) json.decodeFromString<PluginState>(f.readText()) else PluginState()
    } catch (_: Throwable) {
        PluginState()
    }

    private fun mutateState(block: (PluginState) -> PluginState) {
        val next = block(readState())
        File(pluginsDir, STATE_FILE).writeText(json.encodeToString(PluginState.serializer(), next))
    }

    companion object {
        const val MANIFEST_FILE = "manifest.json"
        const val SCRIPT_FILE = "main.js"
        const val STATE_FILE = "state.json"
        const val SKILLS_DIR = "skills"
        const val DATA_DIR = ".data"
    }
}
