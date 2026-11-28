package com.mine.mio.core.repository.android

import android.content.Context
import com.mine.mio.core.datastore.SyncMirrorEditor
import com.mine.mio.core.datastore.SyncMirrorPrefs

// Android SharedPreferences 适配：与升级前同名 XML 文件（mio_theme_mirror / media_settings 等）完全一致，零数据损失。
class AndroidSyncMirrorPrefs(private val context: Context) : SyncMirrorPrefs {
    override fun getString(file: String, key: String, default: String?): String? =
        context.getSharedPreferences(file, Context.MODE_PRIVATE).getString(key, default)

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean =
        context.getSharedPreferences(file, Context.MODE_PRIVATE).getBoolean(key, default)

    override fun edit(file: String, commit: Boolean, block: SyncMirrorEditor.() -> Unit): Boolean {
        val raw = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
        val adapter = object : SyncMirrorEditor {
            override fun putString(key: String, value: String) = apply { raw.putString(key, value) }
            override fun putBoolean(key: String, value: Boolean) = apply { raw.putBoolean(key, value) }
            override fun remove(key: String) = apply { raw.remove(key) }
        }
        block(adapter)
        return if (commit) raw.commit() else {
            raw.apply()
            true
        }
    }
}
