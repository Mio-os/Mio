package com.mine.mio.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SurfacePackDataStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `全新默认配置命中经典简洁骨相与质感材质包，并支持独立切换`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("fresh.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw)
            val initial = ds.effectSettings.first()
            assertEquals(EffectSettings.DEFAULT_STYLE_KIT_ID, initial.styleKitId)
            assertEquals(SurfacePackRecipes.DEFAULT_ID, initial.surfacePackId)
            assertEquals(SurfacePackRecipes.Grain, initial.activeSurfacePack())

            ds.setStyleKitId("mio_floating")
            ds.setSurfacePackId(SurfacePackRecipes.ID_GLASS)
            val updated = ds.effectSettings.first()
            assertEquals("mio_floating", updated.styleKitId)
            assertEquals(SurfacePackRecipes.ID_GLASS, updated.surfacePackId)
            assertEquals(SurfacePackRecipes.Glass, updated.activeSurfacePack())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `保存更新与删除自定义材质包，删除当前激活包后自动回落 Android 默认质感包`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("custom.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw)
            val created = SurfacePackRecipe(
                id = "custom-mist",
                name = "轻透雾面",
                baseKind = SurfaceBaseKind.Glass,
                opacity = 0.68f,
                blurPx = 22f,
                borderOpacity = 0.7f,
            )
            ds.saveCustomSurfacePack(created)
            val afterSave = ds.effectSettings.first()
            assertEquals("custom-mist", afterSave.surfacePackId)
            assertEquals(1, afterSave.customSurfacePacks.size)
            assertEquals("轻透雾面", afterSave.activeSurfacePack().name)

            ds.saveCustomSurfacePack(created.copy(name = "轻透雾面 v2", blurPx = 28f))
            val afterUpdate = ds.effectSettings.first()
            assertEquals(1, afterUpdate.customSurfacePacks.size)
            assertEquals("轻透雾面 v2", afterUpdate.activeSurfacePack().name)
            assertEquals(28f, afterUpdate.activeSurfacePack().blurPx)

            ds.deleteCustomSurfacePack("custom-mist")
            val afterDelete = ds.effectSettings.first()
            assertTrue(afterDelete.customSurfacePacks.isEmpty())
            assertEquals(SurfacePackRecipes.DEFAULT_ID, afterDelete.surfacePackId)
            assertEquals(SurfacePackRecipes.Grain, afterDelete.activeSurfacePack())
        } finally {
            scope.cancel()
        }
    }
}
