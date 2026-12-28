package com.mine.mio.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@Suppress("DEPRECATION")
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

            // 出厂默认：Mio 原风（mio_floating）命中玻璃材质，未微调
            val initial = ds.effectSettings.first()
            assertEquals(EffectSettings.DEFAULT_STYLE_KIT_ID, initial.styleKitId)
            assertEquals(EffectSettings.FLOATING_STYLE_KIT_ID, initial.styleKitId)
            assertEquals(SurfacePackRecipes.Glass, initial.activeSurfacePack())
            assertFalse(initial.isActiveSurfaceCustomized())

            // 在默认 Mio 原风下将材质微调为纯色并调整描边
            ds.updateStyleSurface(
                SurfacePackRecipe(
                    baseKind = SurfaceBaseKind.Solid,
                    opacity = 0.92f,
                    borderOpacity = 0.4f,
                ),
            )
            val floatingTuned = ds.effectSettings.first()
            assertTrue(floatingTuned.isActiveSurfaceCustomized())
            assertEquals(SurfaceBaseKind.Solid, floatingTuned.activeSurfacePack().baseKind)
            assertEquals(0.92f, floatingTuned.activeSurfacePack().opacity)

            // 切往 M3E：命中纯净 Tonal 出厂默认，绝不被默认风格的微调污染
            ds.setStyleKitId(EffectSettings.M3E_STYLE_KIT_ID)
            val m3eDefault = ds.effectSettings.first()
            assertEquals(EffectSettings.M3E_STYLE_KIT_ID, m3eDefault.styleKitId)
            assertEquals(SurfacePackRecipes.Tonal, m3eDefault.activeSurfacePack())
            assertFalse(m3eDefault.isActiveSurfaceCustomized())

            // 切回 Mio 原风：刚才调好的纯色参数原样保留
            ds.setStyleKitId(EffectSettings.DEFAULT_STYLE_KIT_ID)
            val backFloating = ds.effectSettings.first()
            assertTrue(backFloating.isActiveSurfaceCustomized())
            assertEquals(SurfaceBaseKind.Solid, backFloating.activeSurfacePack().baseKind)

            // 切往纯新拟态与液态玻璃：各自命中出厂默认材质，绝不被旧风格微调污染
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
            assertEquals(SurfacePackRecipes.Glass, afterReset.activeSurfacePack())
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
            ds.selectStyleSurfacePreset(SurfacePackRecipes.ID_GRAIN)
            val afterGrain = ds.effectSettings.first()
            assertTrue(afterGrain.isActiveSurfaceCustomized())
            assertEquals(SurfaceBaseKind.Grain, afterGrain.activeSurfacePack().baseKind)

            ds.selectStyleSurfacePreset(SurfacePackRecipes.ID_GLASS)
            val backDefault = ds.effectSettings.first()
            assertFalse(backDefault.isActiveSurfaceCustomized())
            assertTrue(backDefault.surfaceByStyleKit.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `旧版 mio_classic 在 DataStore 与冷启动镜像层均静默迁移至 mio_floating`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val staleSurfaceJson = Json.encodeToString(
                mapOf(
                    EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID to SurfacePackRecipes.Clean.copy(
                        id = "mio_classic-surface",
                        builtIn = false,
                    ),
                ),
            )
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("style_kit_id", EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID)
                    putString("surface_by_style_v2", staleSurfaceJson)
                }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("legacy-classic.preferences_pb").toFile()
            }
            raw.edit { prefs ->
                prefs[stringPreferencesKey("style_kit_id")] = EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID
                prefs[stringPreferencesKey("surface_by_style_v2")] = staleSurfaceJson
            }

            // 首帧镜像与直接读取 EffectMirror 均立刻归一化且丢弃遗留 key
            val mirror = EffectMirror(mirrorPrefs)
            assertEquals("mio_floating", mirror.snapshot().styleKitId)
            assertTrue(mirror.snapshot().surfaceByStyleKit.isEmpty())

            // EffectMirror.write 在真正落盘前同样归一化 styleKitId 并过滤遗留 mio_classic 覆盖项
            val writeMirrorPrefs = InMemorySyncMirrorPrefs()
            val writeMirror = EffectMirror(writeMirrorPrefs)
            writeMirror.write(
                EffectSettings(
                    avatarSurge = false,
                    styleKitId = EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID,
                    surfaceByStyleKit = mapOf(
                        EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID to SurfacePackRecipes.Clean,
                    ),
                ),
            )
            assertEquals("mio_floating", writeMirrorPrefs.getString(UI_STARTUP_MIRROR_FILE, "style_kit_id"))
            assertFalse(
                writeMirrorPrefs.getString(UI_STARTUP_MIRROR_FILE, "surface_by_style_v2").orEmpty()
                    .contains(EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID),
            )

            val ds = SettingsDataStore(raw, mirrorPrefs)
            assertEquals("mio_floating", ds.effectSettingsSnapshot().styleKitId)
            assertTrue(ds.effectSettingsSnapshot().surfaceByStyleKit.isEmpty())

            val loaded = ds.effectSettings.first()
            assertEquals(EffectSettings.DEFAULT_STYLE_KIT_ID, loaded.styleKitId)
            assertEquals(SurfacePackRecipes.Glass, loaded.activeSurfacePack())
            assertTrue(loaded.surfaceByStyleKit.isEmpty())

            // 未调用 setStyleKitId 前直接微调与重置：覆盖项挂载到 mio_floating，重置后不残留 mio_classic
            ds.updateStyleSurface(SurfacePackRecipes.Clean)
            val tuned = ds.effectSettings.first()
            assertEquals(setOf("mio_floating"), tuned.surfaceByStyleKit.keys)
            assertEquals(SurfaceBaseKind.Solid, tuned.activeSurfacePack().baseKind)
            assertFalse(
                raw.data.first()[stringPreferencesKey("surface_by_style_v2")].orEmpty()
                    .contains(EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID),
            )

            ds.resetStyleSurface()
            val afterReset = ds.effectSettings.first()
            assertTrue(afterReset.surfaceByStyleKit.isEmpty())
            assertFalse(
                raw.data.first()[stringPreferencesKey("surface_by_style_v2")].orEmpty()
                    .contains(EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID),
            )

            // normalizeStyleKitId 边界校验
            assertEquals("mio_floating", EffectSettings.normalizeStyleKitId(null))
            assertEquals("mio_floating", EffectSettings.normalizeStyleKitId(""))
            assertEquals("mio_floating", EffectSettings.normalizeStyleKitId("  "))
            assertEquals("mio_floating", EffectSettings.normalizeStyleKitId("mio_classic"))
            assertEquals("mio_floating", EffectSettings.normalizeStyleKitId(" mio_classic "))
            assertEquals("mio_m3e", EffectSettings.normalizeStyleKitId("mio_m3e"))
            assertEquals("custom_pack_v1", EffectSettings.normalizeStyleKitId("custom_pack_v1"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `M3E 命中纯净 Tonal 基底且 Glass 关闭色散折射透镜`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            assertFalse(SurfaceBaseKind.Tonal.supportsBlur)
            assertFalse(SurfaceBaseKind.Tonal.supportsGrain)
            assertTrue(SurfaceBaseKind.Tonal.locksFullOpacity)
            assertFalse(SurfaceBaseKind.Tonal.suspendsWallpaper)
            assertFalse(SurfaceBaseKind.Tonal.usesChromaticNavLens)

            assertFalse(SurfaceBaseKind.Glass.usesChromaticNavLens)
            assertTrue(SurfaceBaseKind.LiquidGlass.usesChromaticNavLens)

            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("m3e-tonal.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw)
            ds.setStyleKitId(EffectSettings.M3E_STYLE_KIT_ID)
            val m3e = ds.effectSettings.first()
            val pack = m3e.activeSurfacePack()
            assertEquals(SurfacePackRecipes.Tonal, pack)
            assertEquals("tonal", pack.id)
            assertEquals("色调层级", pack.name)
            assertEquals(1f, pack.opacity)
            assertEquals(0f, pack.blurPx)
            assertEquals(0f, pack.grainOpacity)
            assertEquals(0f, pack.borderOpacity)
            assertTrue(pack.builtIn)

            val clamped = SurfacePackRecipes.Tonal.copy(
                opacity = 0.5f,
                blurPx = 20f,
                grainOpacity = 0.3f,
            ).normalized()
            assertEquals(1f, clamped.opacity)
            assertEquals(0f, clamped.blurPx)
            assertEquals(0f, clamped.grainOpacity)
        } finally {
            scope.cancel()
        }
    }
}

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
