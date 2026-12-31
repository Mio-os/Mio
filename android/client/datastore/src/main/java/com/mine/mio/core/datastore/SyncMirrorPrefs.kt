package com.mine.mio.core.datastore

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Properties

// 轻量同步键值存储端口：Android 端由 core:repository-android 注入 SharedPreferences 实现
// （全部首帧镜像合一入 ui_startup_mirror，与 media_settings 共用）；纯 JVM 端提供 NoOp 与 Properties 文件实现。
internal const val UI_STARTUP_MIRROR_FILE = "ui_startup_mirror"

interface SyncMirrorEditor {
    fun putString(key: String, value: String): SyncMirrorEditor
    fun putBoolean(key: String, value: Boolean): SyncMirrorEditor
    fun remove(key: String): SyncMirrorEditor
}

interface SyncMirrorPrefs {
    fun getString(file: String, key: String, default: String? = null): String?
    fun getBoolean(file: String, key: String, default: Boolean = false): Boolean
    fun edit(file: String, commit: Boolean = false, block: SyncMirrorEditor.() -> Unit): Boolean
}

object NoOpSyncMirrorPrefs : SyncMirrorPrefs {
    private val noopEditor = object : SyncMirrorEditor {
        override fun putString(key: String, value: String) = this
        override fun putBoolean(key: String, value: Boolean) = this
        override fun remove(key: String) = this
    }

    override fun getString(file: String, key: String, default: String?): String? = default
    override fun getBoolean(file: String, key: String, default: Boolean): Boolean = default
    override fun edit(file: String, commit: Boolean, block: SyncMirrorEditor.() -> Unit): Boolean {
        block(noopEditor)
        return true
    }
}

// 纯 JVM 文件持久化键值存储（桌面 / 服务器端用于保留轻量配置如 media_settings）。
// 落盘走临时文件 fd.sync() + Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)，绝不原地覆盖截断目标文件。
class PropertiesSyncMirrorPrefs(private val dir: File) : SyncMirrorPrefs {
    private val lock = Any()
    private val cache = HashMap<String, Properties>()

    private fun load(file: String): Properties = cache.getOrPut(file) {
        val props = Properties()
        val target = File(dir, "$file.properties")
        if (target.isFile) runCatching { target.inputStream().use(props::load) }
        props
    }

    override fun getString(file: String, key: String, default: String?): String? = synchronized(lock) {
        load(file).getProperty(key) ?: default
    }

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean = synchronized(lock) {
        load(file).getProperty(key)?.toBooleanStrictOrNull() ?: default
    }

    override fun edit(file: String, commit: Boolean, block: SyncMirrorEditor.() -> Unit): Boolean = synchronized(lock) {
        val props = load(file)
        val editor = object : SyncMirrorEditor {
            override fun putString(key: String, value: String) = apply { props.setProperty(key, value) }
            override fun putBoolean(key: String, value: Boolean) = apply { props.setProperty(key, value.toString()) }
            override fun remove(key: String) = apply { props.remove(key) }
        }
        block(editor)
        runCatching {
            dir.mkdirs()
            val target = File(dir, "$file.properties")
            val tmp = File(dir, "$file.properties.new")
            try {
                FileOutputStream(tmp).use { out ->
                    props.store(out, null)
                    out.fd.sync()
                }
                try {
                    Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (_: Exception) {
                    Files.move(tmp.toPath(), target.toPath(), REPLACE_EXISTING)
                }
                true
            } finally {
                tmp.delete()
            }
        }.getOrDefault(false)
    }
}
