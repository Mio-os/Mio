package com.mine.mio.core.datastore

import com.mine.mio.core.datastore.di.dataStoreCoreModule
import com.mine.mio.core.model.ColorMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.dsl.koinApplication
import java.io.File

class DataStoreCoreJvmTest {

    @Test
    fun `persists settings, selection, and properties mirror across reopen`(@TempDir root: File) = runBlocking {
        val dsDir = File(root, "datastore")
        val mirrorDir = File(root, "mirrors")

        val app1 = koinApplication {
            modules(dataStoreCoreModule(dir = { dsDir }, mirrors = { PropertiesSyncMirrorPrefs(mirrorDir) }))
        }
        try {
            val settings = app1.koin.get<SettingsDataStore>()
            val prefs = app1.koin.get<PreferenceSettingsDataStore>()
            val selection = app1.koin.get<SelectionDataStore>()

            settings.setColorMode(ColorMode.Dark)
            prefs.setMermaid(true)
            selection.setAssistantAndSession("a-1", "s-1")

            assertEquals(ColorMode.Dark, settings.themeSettings.first().colorMode)
            assertTrue(prefs.preferenceSettings.first().mermaid)
            assertEquals("a-1", selection.assistantId.first())
            assertEquals("s-1", selection.sessionId.first())
            // 验证同步镜像与重启读回
            assertEquals("a-1", selection.startupSnapshot().assistantId)
            assertEquals("s-1", selection.startupSnapshot().sessionId)
            assertTrue(File(dsDir, "settings.preferences_pb").isFile)
        } finally {
            app1.close()
        }

        // 模拟进程重启后新建 PropertiesSyncMirrorPrefs 读回（全部首帧镜像已合一至 ui_startup_mirror）
        val reopenedMirror = PropertiesSyncMirrorPrefs(mirrorDir)
        assertEquals("a-1", reopenedMirror.getString(UI_STARTUP_MIRROR_FILE, "assistant_id", ""))
        assertEquals("s-1", reopenedMirror.getString(UI_STARTUP_MIRROR_FILE, "session_id", ""))
        assertEquals(listOf("$UI_STARTUP_MIRROR_FILE.properties"), mirrorDir.listFiles()?.map { it.name }.orEmpty())
    }

    @Test
    fun `properties mirror atomically replaces existing file across repeated edits`(@TempDir root: File) {
        val prefs = PropertiesSyncMirrorPrefs(root)
        assertTrue(prefs.edit("media_settings", commit = true) {
            putString("storage", "r2-first")
            putBoolean("cloud", true)
            putString("ephemeral", "old")
        })
        // 目标文件已存在时的第二次与第三次覆盖写入（含删除键）
        assertTrue(prefs.edit("media_settings", commit = true) {
            putString("storage", "r2-second")
            putBoolean("cloud", false)
            remove("ephemeral")
        })
        assertTrue(prefs.edit("media_settings", commit = true) {
            putString("storage", "r2-third")
        })

        // 不残留临时文件，重启新实例可读回最新值
        assertEquals(listOf("media_settings.properties"), root.listFiles()?.map { it.name }.orEmpty())
        val reopened = PropertiesSyncMirrorPrefs(root)
        assertEquals("r2-third", reopened.getString("media_settings", "storage", ""))
        assertEquals(false, reopened.getBoolean("media_settings", "cloud", true))
        assertEquals(null, reopened.getString("media_settings", "ephemeral", null))
    }

    @Test
    fun `font mirror restores snapshot and skips redundant disk writes when unchanged`(@TempDir root: File) = runBlocking {
        val dsDir = File(root, "datastore")
        val backing = PropertiesSyncMirrorPrefs(File(root, "mirrors"))
        var editCount = 0
        val counting = object : SyncMirrorPrefs {
            override fun getString(file: String, key: String, default: String?): String? = backing.getString(file, key, default)
            override fun getBoolean(file: String, key: String, default: Boolean): Boolean = backing.getBoolean(file, key, default)
            override fun edit(file: String, commit: Boolean, block: SyncMirrorEditor.() -> Unit): Boolean {
                editCount++
                return backing.edit(file, commit, block)
            }
        }
        val app1 = koinApplication {
            modules(dataStoreCoreModule(dir = { dsDir }, mirrors = { counting }))
        }
        try {
            val settings = app1.koin.get<SettingsDataStore>()
            settings.setFontGroupId("serif-custom")
            settings.setFontSize(18)
            settings.setFontWeight(500)
            assertEquals("serif-custom", settings.fontSettings.first().fontGroupId)
            assertEquals(18, settings.fontSettingsSnapshot().fontSize)
            assertEquals(500, settings.fontSettingsSnapshot().fontWeight)
            val writesAfterFirstRead = editCount
            // 再次读取未变更流：内存相等短路，零额外 edit 写盘
            assertEquals("serif-custom", settings.fontSettings.first().fontGroupId)
            assertEquals(writesAfterFirstRead, editCount)
        } finally {
            app1.close()
        }

        // 重启后新实例：首帧直接从 theme_mirror 读回字体，且读 DataStore 时零冗余反写
        val app2 = koinApplication {
            modules(dataStoreCoreModule(dir = { dsDir }, mirrors = { counting }))
        }
        try {
            val settings = app2.koin.get<SettingsDataStore>()
            val before = editCount
            val snap = settings.fontSettingsSnapshot()
            assertEquals("serif-custom", snap.fontGroupId)
            assertEquals(18, snap.fontSize)
            assertEquals(500, snap.fontWeight)
            assertEquals(snap, settings.fontSettings.first())
            assertEquals(before, editCount)
        } finally {
            app2.close()
        }
    }

    @Test
    fun `legacy macaron themeId migrates transparently to holst across datastore and startup mirror`(@TempDir root: File) = runBlocking {
        val dsDir = File(root, "datastore")
        val mirrorDir = File(root, "mirrors")
        val mirrorPrefs = PropertiesSyncMirrorPrefs(mirrorDir)
        mirrorPrefs.edit(UI_STARTUP_MIRROR_FILE, commit = true) {
            putString("theme_id", "macaron")
        }

        val app = koinApplication {
            modules(dataStoreCoreModule(dir = { dsDir }, mirrors = { mirrorPrefs }))
        }
        try {
            val settings = app.koin.get<SettingsDataStore>()
            assertEquals("holst", settings.themeSettingsSnapshot().themeId)
            settings.setThemeId("macaron")
            assertEquals("holst", settings.themeSettings.first().themeId)
        } finally {
            app.close()
        }
    }
}
