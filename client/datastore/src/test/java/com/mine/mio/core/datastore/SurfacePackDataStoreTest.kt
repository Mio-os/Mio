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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SurfacePackDataStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `不同 UI 风格各自拥有默认材质并独立记忆微调互不干扰`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("per-style.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw)

            // 出厂默认：经典简洁命中质感材质，未微调
            val initial = ds.effectSettings.first()
            assertEquals(EffectSettings.DEFAULT_STYLE_KIT_ID, initial.styleKitId)
            assertEquals(SurfacePackRecipes.Grain, initial.activeSurfacePack())
            assertFalse(initial.isActiveSurfaceCustomized())

            // 在经典简洁下将材质微调为纯色并调整描边
            ds.updateStyleSurface(
                SurfacePackRecipe(
                    baseKind = SurfaceBaseKind.Solid,
                    opacity = 0.92f,
                    borderOpacity = 0.4f,
                ),
            )
            val classicTuned = ds.effectSettings.first()
            assertTrue(classicTuned.isActiveSurfaceCustomized())
            assertEquals(SurfaceBaseKind.Solid, classicTuned.activeSurfacePack().baseKind)
            assertEquals(0.92f, classicTuned.activeSurfacePack().opacity)

            // 切往沉浸悬浮：命中沉浸悬浮出厂默认（玻璃），绝不被经典简洁的微调污染
            ds.setStyleKitId(EffectSettings.FLOATING_STYLE_KIT_ID)
            val floatingDefault = ds.effectSettings.first()
            assertEquals(EffectSettings.FLOATING_STYLE_KIT_ID, floatingDefault.styleKitId)
            assertEquals(SurfacePackRecipes.Glass, floatingDefault.activeSurfacePack())
            assertFalse(floatingDefault.isActiveSurfaceCustomized())

            // 切回经典简洁：刚才调好的纯色参数原样保留；点恢复默认后回到质感出厂默认
            ds.setStyleKitId(EffectSettings.DEFAULT_STYLE_KIT_ID)
            val backClassic = ds.effectSettings.first()
            assertTrue(backClassic.isActiveSurfaceCustomized())
            assertEquals(SurfaceBaseKind.Solid, backClassic.activeSurfacePack().baseKind)

            // 切往纯新拟态与 iOS 液态玻璃：各自命中出厂默认材质，绝不被旧风格微调污染
            ds.setStyleKitId(EffectSettings.NEUMORPHISM_STYLE_KIT_ID)
            val neuDefault = ds.effectSettings.first()
            assertEquals(SurfacePackRecipes.Neumorphism, neuDefault.activeSurfacePack())
            assertFalse(neuDefault.isActiveSurfaceCustomized())

            ds.setStyleKitId(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)
            val lgDefault = ds.effectSettings.first()
            assertEquals(SurfacePackRecipes.LiquidGlass, lgDefault.activeSurfacePack())
            assertFalse(lgDefault.isActiveSurfaceCustomized())

            ds.setStyleKitId(EffectSettings.DEFAULT_STYLE_KIT_ID)
            ds.resetStyleSurface()
            val afterReset = ds.effectSettings.first()
            assertFalse(afterReset.isActiveSurfaceCustomized())
            assertEquals(SurfacePackRecipes.Grain, afterReset.activeSurfacePack())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `切换内置档位回到风格默认时自动清理冗余覆盖项`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("preset-clean.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw)
            ds.selectStyleSurfacePreset(SurfacePackRecipes.ID_GLASS)
            val afterGlass = ds.effectSettings.first()
            assertTrue(afterGlass.isActiveSurfaceCustomized())
            assertEquals(SurfaceBaseKind.Glass, afterGlass.activeSurfacePack().baseKind)

            ds.selectStyleSurfacePreset(SurfacePackRecipes.ID_GRAIN)
            val backDefault = ds.effectSettings.first()
            assertFalse(backDefault.isActiveSurfaceCustomized())
            assertTrue(backDefault.surfaceByStyleKit.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
