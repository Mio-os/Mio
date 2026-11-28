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
            val tools = app1.koin.get<ToolSettingsDataStore>()

            settings.setColorMode(ColorMode.Dark)
            prefs.setMermaid(true)
            selection.setAssistantAndSession("a-1", "s-1")
            tools.setVercelGatewayApiKey("vg-key")

            assertEquals(ColorMode.Dark, settings.themeSettings.first().colorMode)
            assertTrue(prefs.preferenceSettings.first().mermaid)
            assertEquals("a-1", selection.assistantId.first())
            assertEquals("s-1", selection.sessionId.first())
            assertEquals("vg-key", tools.vercelGatewayApiKey.first())
            // 验证同步镜像与重启读回
            assertEquals("a-1", selection.startupSnapshot().assistantId)
            assertEquals("s-1", selection.startupSnapshot().sessionId)
            assertTrue(File(dsDir, "settings.preferences_pb").isFile)
        } finally {
            app1.close()
        }

        // 模拟进程重启后新建 PropertiesSyncMirrorPrefs 读回
        val reopenedMirror = PropertiesSyncMirrorPrefs(mirrorDir)
        assertEquals("a-1", reopenedMirror.getString("startup_mirror", "assistant_id", ""))
        assertEquals("s-1", reopenedMirror.getString("startup_mirror", "session_id", ""))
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
}
