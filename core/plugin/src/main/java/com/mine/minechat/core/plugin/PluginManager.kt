package com.mine.minechat.core.plugin

import com.mine.minechat.core.domain.tool.Tool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.mozilla.javascript.Context
import org.mozilla.javascript.RhinoException
import java.io.File
import java.util.zip.ZipInputStream

// 已装插件运行时视图（扫描产物）。
data class InstalledPlugin(
    val manifest: PluginManifest,
    val script: String,
    val enabled: Boolean,
    val dir: File,
)

// 暂存包（zip 导入后、授权安装前的待审视图）；keepSource = 安装后保留源目录（工作环境生成区，重装 = 升级）。
data class StagedPlugin(
    val manifest: PluginManifest,
    val stagingDir: File,
    val keepSource: Boolean = false,
)

// 生成区候选（AI 在工作环境 /workspace 写完的插件，待用户一键安装）。
data class DevPlugin(
    val manifest: PluginManifest,
    val dir: File,
    val envName: String,
)

// 插件管理器：目录扫描 / staging 安装门 / 启停卸载 / zip 暂存 / 生成区扫描。
// 存储 = pluginsDir/<id>/{manifest.json, main.js} 文件系统即真相（无表无迁移，同 workenv 口径）；
// 启停态 = pluginsDir/state.json（派生便利非安全边界——损坏按全启用兜底；真正的门 = 安装授权 + 卸载）。
// devEnvsRoot = 工作环境 envs 根（filesDir/workenv/envs，app 装配面注入；null = 无生成区扫描面）。
class PluginManager(
    private val pluginsDir: File,
    private val devEnvsRoot: File? = null,
) {

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class PluginState(val enabled: Map<String, Boolean> = emptyMap())

    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    init {
        pluginsDir.mkdirs()
        refresh()
    }

    // 重扫目录并合成启停态。
    fun refresh() {
        val state = readState()
        _plugins.value = pluginsDir.listFiles { f -> f.isDirectory }
            ?.mapNotNull { dir ->
                val manifestFile = File(dir, MANIFEST_FILE)
                val scriptFile = File(dir, SCRIPT_FILE)
                if (!manifestFile.exists() || !scriptFile.exists()) return@mapNotNull null
                try {
                    InstalledPlugin(
                        manifest = PluginManifestParser.parse(manifestFile.readText()),
                        script = scriptFile.readText(),
                        enabled = state.enabled[dir.name] ?: true,
                        dir = dir,
                    )
                } catch (e: PluginException) {
                    null // 坏插件跳过不炸扫描（可读失败留待管理页展示重装/卸载）
                }
            }
            ?.sortedBy { it.manifest.name }
            ?: emptyList()
    }

    // 当前插件工具面（enabled 插件；每次现建——量小，resolveTurn 每步现取口径）。
    fun pluginTools(): List<Tool> = _plugins.value
        .filter { it.enabled }
        .flatMap { p ->
            val bridges = PluginBridges.forPermissions(p.manifest.permissions)
            p.manifest.tools.map { spec -> PluginTool(p.manifest, spec, p.script, bridges) }
        }

    // zip → 暂存目录（T4 .minepkg 导入第一步）：解压 + zip-slip 守卫 + manifest 预检；授权安装走 installFrom。
    // stagingRoot 缺省 = pluginsDir 同级 plugin-staging（filesDir 下，卸载/清缓存语义清晰）。
    fun stageFromZip(zipBytes: ByteArray, stagingRoot: File = File(pluginsDir.parentFile, "plugin-staging")): StagedPlugin {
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
        return StagedPlugin(manifest, stagingDir)
    }

    // 授权安装（D6 安装门后的落地）：预检 → 原子换位 → 重扫。existingToolNames = 现役工具名（撞名拒装）。
    // removeSource = 安装后删源目录（zip 暂存默认删；工作环境生成区保留 = 源码真相，重装 = 升级）。
    fun installFrom(stagingDir: File, existingToolNames: Set<String>, removeSource: Boolean = true): PluginManifest {
        val manifest = precheck(stagingDir)
        val incoming = manifest.tools.map { it.name }.toSet()
        val clash = incoming.intersect(existingToolNames)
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
        refresh()
        return manifest
    }

    // 生成区扫描：各工作环境 /workspace（= envs/<id>/files）根与其一级子目录里「manifest.json + main.js」齐备的目录。
    // 坏 manifest 跳过不炸（列表只展示能装的）；env 名取 meta.json 的 name，缺失回落 env id。
    fun scanDevPlugins(): List<DevPlugin> {
        val envsRoot = devEnvsRoot ?: return emptyList()
        return envsRoot.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedBy { it.name }
            .flatMap { envDir ->
                val envName = readEnvName(envDir)
                val workspace = File(envDir, "files")
                candidateDirs(workspace).map { dir ->
                    DevPlugin(manifest = PluginManifestParser.parse(File(dir, MANIFEST_FILE).readText()), dir = dir, envName = envName)
                }
            }
    }

    // 候选目录 = workspace 根（整个工作区就是一个插件）+ 一级子目录（一插件一目录）。
    private fun candidateDirs(workspace: File): List<File> {
        if (!workspace.isDirectory) return emptyList()
        val result = mutableListOf<File>()
        if (looksLikePlugin(workspace)) result.add(workspace)
        workspace.listFiles { f -> f.isDirectory }.orEmpty()
            .filter { looksLikePlugin(it) }
            .forEach { result.add(it) }
        return result.filter { dir ->
            // 坏 manifest 不进候选（parse 抛 = 跳过）
            runCatching { PluginManifestParser.parse(File(dir, MANIFEST_FILE).readText()) }.isSuccess
        }
    }

    private fun looksLikePlugin(dir: File) = File(dir, MANIFEST_FILE).isFile && File(dir, SCRIPT_FILE).isFile

    // env 显示名：meta.json 的 name 字段（宽容读取，损坏/缺失回落 env 目录名）。
    private fun readEnvName(envDir: File): String = try {
        val meta = File(envDir, "meta.json")
        if (!meta.isFile) envDir.name else envNameOrNull(meta.readText()) ?: envDir.name
    } catch (e: Throwable) {
        envDir.name
    }

    private fun envNameOrNull(text: String): String? = try {
        (json.parseToJsonElement(text) as? JsonObject)
            ?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }
    } catch (e: Throwable) {
        null
    }

    // 预检：manifest 解析校验 + main.js 语法编译检查 + 工具函数在场干跑（无桥执行零风险）。
    private fun precheck(dir: File): PluginManifest {
        val manifestFile = File(dir, MANIFEST_FILE)
        if (!manifestFile.exists()) throw PluginException("缺少 manifest.json")
        val scriptFile = File(dir, SCRIPT_FILE)
        if (!scriptFile.exists()) throw PluginException("缺少 main.js")
        val manifest = PluginManifestParser.parse(manifestFile.readText())
        val script = scriptFile.readText()
        compileCheck(script)
        manifest.tools.forEach { spec ->
            val probe = "$script\n;typeof ${spec.name};"
            val kind = try {
                PluginSandbox().execute(probe, scriptName = "${manifest.id}/precheck.js")
            } catch (e: PluginSandboxException) {
                throw PluginException("安装干跑失败（脚本顶层执行出错）：${e.message}")
            }
            if (kind != "function") throw PluginException("main.js 缺少工具函数 ${spec.name}（JS 契约：与工具同名的函数）")
        }
        return manifest
    }

    // 语法编译检查：只编译不执行（裸 Context 安全——compileString 不跑代码）。
    private fun compileCheck(script: String) {
        val cx = Context.enter()
        try {
            cx.optimizationLevel = -1
            cx.compileString(script, SCRIPT_FILE, 1, null)
        } catch (e: RhinoException) {
            throw PluginException("main.js 语法检查失败：${e.message}")
        } finally {
            Context.exit()
        }
    }

    fun uninstall(id: String) {
        File(pluginsDir, id).deleteRecursively()
        mutateState { it.copy(enabled = it.enabled - id) }
        refresh()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        mutateState { it.copy(enabled = it.enabled + (id to enabled)) }
        refresh()
    }

    private fun readState(): PluginState = try {
        val f = File(pluginsDir, STATE_FILE)
        if (f.exists()) json.decodeFromString<PluginState>(f.readText()) else PluginState()
    } catch (e: Throwable) {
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
    }
}
