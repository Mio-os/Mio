package com.mine.mio.core.datastore

internal class InMemorySyncMirrorPrefs : SyncMirrorPrefs {
    private val files = mutableMapOf<String, MutableMap<String, Any>>()

    @Synchronized
    override fun getString(file: String, key: String, default: String?): String? =
        files[file]?.get(key) as? String ?: default

    @Synchronized
    override fun getBoolean(file: String, key: String, default: Boolean): Boolean =
        files[file]?.get(key) as? Boolean ?: default

    @Synchronized
    override fun edit(file: String, commit: Boolean, block: SyncMirrorEditor.() -> Unit): Boolean {
        val map = files.getOrPut(file) { mutableMapOf() }
        val editor = object : SyncMirrorEditor {
            override fun putString(key: String, value: String) = apply { map[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { map[key] = value }
            override fun remove(key: String) = apply { map.remove(key) }
        }
        block(editor)
        return true
    }
}
