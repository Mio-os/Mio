package com.mine.mio.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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

    @Test
    fun `老存档含 mio_classic 与跨基底及损坏条目共存时单条容错迁移且不崩溃`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mixedLegacyJson = """
                {
                  "mio_classic": {"baseKind": "Glass", "opacity": 0.65, "blurPx": 12.0, "borderOpacity": 0.3},
                  "mio_floating": {"baseKind": "Solid", "opacity": 0.9, "blurPx": 0.0, "borderOpacity": 0.4},
                  "mio_liquid_glass": {"baseKind": "Solid", "opacity": 0.85, "blurPx": 10.0, "borderOpacity": 0.5},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.4},
                  "mio_m3e": {"baseKind": "Tonal", "opacity": 1.0, "borderOpacity": 0.2},
                  "mio_corrupt_entry": "not-a-json-object"
                }
            """.trimIndent()
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("style_kit_id", EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID)
                    putString("surface_by_style_v2", mixedLegacyJson)
                }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("legacy-mixed-isolate.preferences_pb").toFile()
            }
            raw.edit { prefs ->
                prefs[stringPreferencesKey("style_kit_id")] = EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID
                prefs[stringPreferencesKey("surface_by_style_v2")] = mixedLegacyJson
            }

            val ds = SettingsDataStore(raw, mirrorPrefs)
            val expected = mapOf(
                EffectSettings.NEUMORPHISM_STYLE_KIT_ID to mapOf(
                    "bevel_strength" to StyleTuningValue.FloatVal(0.4f),
                ),
            )

            // Mirror 首帧快照与 DataStore 流必须给出完全一致的迁移结果
            val snap = ds.effectSettingsSnapshot()
            assertEquals(EffectSettings.FLOATING_STYLE_KIT_ID, snap.styleKitId)
            assertEquals(expected, snap.tuningByStyleKit)

            val loaded = ds.effectSettings.first()
            assertEquals(EffectSettings.FLOATING_STYLE_KIT_ID, loaded.styleKitId)
            assertEquals(expected, loaded.tuningByStyleKit)

            // mio_floating 损坏条目 + mio_liquid_glass 跨基底 Glass 与合法 mio_neumorphism 共存
            val brokenFloatingJson = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": "corrupt", "blurPx": [1, 2], "borderOpacity": null},
                  "mio_liquid_glass": {"baseKind": "Glass", "opacity": 0.7, "blurPx": 18.0, "borderOpacity": 0.6},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.4}
                }
            """.trimIndent()
            val mirrorPrefs2 = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("surface_by_style_v2", brokenFloatingJson)
                }
            }
            val raw2 = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("legacy-broken-floating.preferences_pb").toFile()
            }
            raw2.edit { prefs ->
                prefs[stringPreferencesKey("surface_by_style_v2")] = brokenFloatingJson
            }
            val ds2 = SettingsDataStore(raw2, mirrorPrefs2)
            assertEquals(expected, ds2.effectSettingsSnapshot().tuningByStyleKit)
            assertEquals(expected, ds2.effectSettings.first().tuningByStyleKit)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `同基底老存档迁移映射浮点微调键并过滤非有限数值与跨基底条目`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val validLegacyJson = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.72, "blurPx": 20.0, "borderOpacity": 0.5},
                  "mio_liquid_glass": {"baseKind": "LiquidGlass", "opacity": 0.66, "blurPx": 24.0, "borderOpacity": 0.75}
                }
            """.trimIndent()
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("surface_by_style_v2", validLegacyJson)
                }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("legacy-same-base.preferences_pb").toFile()
            }
            raw.edit { prefs ->
                prefs[stringPreferencesKey("surface_by_style_v2")] = validLegacyJson
            }

            val expected = mapOf(
                EffectSettings.FLOATING_STYLE_KIT_ID to mapOf(
                    "surface_opacity" to StyleTuningValue.FloatVal(0.72f),
                    "surface_blur" to StyleTuningValue.FloatVal(20f),
                    "border_strength" to StyleTuningValue.FloatVal(0.5f),
                ),
                EffectSettings.LIQUID_GLASS_STYLE_KIT_ID to mapOf(
                    "glass_opacity" to StyleTuningValue.FloatVal(0.66f),
                    "glass_blur" to StyleTuningValue.FloatVal(24f),
                    "rim_strength" to StyleTuningValue.FloatVal(0.75f),
                ),
            )
            val ds = SettingsDataStore(raw, mirrorPrefs)
            assertEquals(expected, ds.effectSettingsSnapshot().tuningByStyleKit)
            assertEquals(expected, ds.effectSettings.first().tuningByStyleKit)

            // 非有限数值（1e39 / -1e39 溢出 Infinity / "NaN"）与跨基底（Solid）过滤，键存在但损坏绝不回落默认值
            val edgeLegacyJson = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 1e39, "blurPx": 18.0, "borderOpacity": "NaN"},
                  "mio_liquid_glass": {"baseKind": "LiquidGlass", "opacity": -1e39, "blurPx": 20.0, "borderOpacity": "NaN"},
                  "mio_neumorphism": {"baseKind": "Solid", "borderOpacity": 0.5}
                }
            """.trimIndent()
            val edgeMirror = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("surface_by_style_v2", edgeLegacyJson)
                }
            }
            val edgeRaw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("legacy-non-finite.preferences_pb").toFile()
            }
            edgeRaw.edit { prefs ->
                prefs[stringPreferencesKey("surface_by_style_v2")] = edgeLegacyJson
            }
            val edgeDs = SettingsDataStore(edgeRaw, edgeMirror)
            val expectedEdge = mapOf(
                EffectSettings.FLOATING_STYLE_KIT_ID to mapOf(
                    "surface_blur" to StyleTuningValue.FloatVal(18f),
                ),
                EffectSettings.LIQUID_GLASS_STYLE_KIT_ID to mapOf(
                    "glass_blur" to StyleTuningValue.FloatVal(20f),
                ),
            )
            assertEquals(expectedEdge, edgeDs.effectSettingsSnapshot().tuningByStyleKit)
            assertEquals(expectedEdge, edgeDs.effectSettings.first().tuningByStyleKit)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `写微调值与重置后不启动 Flow 收集立即同步刷新 EffectMirror 快照且过滤非有限浮点`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mirrorPrefs = InMemorySyncMirrorPrefs()
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("immediate-mirror.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw, mirrorPrefs)

            // 全程不启动 ds.effectSettings 收集，写完立刻读 snapshot 必须立即可见
            ds.setStyleTuningValue(
                EffectSettings.FLOATING_STYLE_KIT_ID,
                "surface_opacity",
                StyleTuningValue.FloatVal(0.8f),
            )
            ds.setStyleTuningValue(
                EffectSettings.FLOATING_STYLE_KIT_ID,
                "enable_bloom",
                StyleTuningValue.BoolVal(true),
            )
            ds.setStyleTuningValue(
                EffectSettings.FLOATING_STYLE_KIT_ID,
                "preset_tag",
                StyleTuningValue.TextVal("frosted"),
            )
            // 非有限浮点必须静默忽略且不崩溃、不污染已有键值
            ds.setStyleTuningValue(
                EffectSettings.FLOATING_STYLE_KIT_ID,
                "bad_nan",
                StyleTuningValue.FloatVal(Float.NaN),
            )
            ds.setStyleTuningValue(
                EffectSettings.FLOATING_STYLE_KIT_ID,
                "bad_inf",
                StyleTuningValue.FloatVal(Float.POSITIVE_INFINITY),
            )
            ds.setStyleTuningValue(
                EffectSettings.FLOATING_STYLE_KIT_ID,
                "bad_neg_inf",
                StyleTuningValue.FloatVal(Float.NEGATIVE_INFINITY),
            )

            val expectedFloating = mapOf(
                "surface_opacity" to StyleTuningValue.FloatVal(0.8f),
                "enable_bloom" to StyleTuningValue.BoolVal(true),
                "preset_tag" to StyleTuningValue.TextVal("frosted"),
            )
            assertEquals(expectedFloating, ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(expectedFloating, EffectMirror(mirrorPrefs).snapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])

            // 其它 EffectSettings 写操作同样不依赖 Flow 收集即时同步 Mirror
            ds.setStyleKitId(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)
            assertEquals(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID, ds.effectSettingsSnapshot().styleKitId)
            ds.setMessageAnimation(true)
            assertEquals(true, ds.effectSettingsSnapshot().messageAnimation)

            // 重置微调后同样无需 Flow 收集立刻在快照与持久化镜像中清零
            ds.resetStyleTuning(EffectSettings.FLOATING_STYLE_KIT_ID)
            assertNull(ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(EffectMirror(mirrorPrefs).snapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(ds.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `重置老存档迁移出的风格微调后冷重启不会从旧 surface_by_style_v2 复活`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val legacyJson = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.72, "blurPx": 20.0},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.4}
                }
            """.trimIndent()
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("surface_by_style_v2", legacyJson)
                }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("reset-migrated.preferences_pb").toFile()
            }
            raw.edit { prefs ->
                prefs[stringPreferencesKey("surface_by_style_v2")] = legacyJson
            }
            val ds = SettingsDataStore(raw, mirrorPrefs)
            assertEquals(
                StyleTuningValue.FloatVal(0.72f),
                ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID]?.get("surface_opacity"),
            )

            ds.resetStyleTuning(EffectSettings.FLOATING_STYLE_KIT_ID)
            assertNull(ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(
                mapOf("bevel_strength" to StyleTuningValue.FloatVal(0.4f)),
                ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID],
            )

            // 模拟进程冷重启：全新 SettingsDataStore 与 EffectMirror 均不得复活已重置的 mio_floating
            val reopened = SettingsDataStore(raw, mirrorPrefs)
            assertNull(reopened.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(reopened.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(
                mapOf("bevel_strength" to StyleTuningValue.FloatVal(0.4f)),
                reopened.effectSettings.first().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID],
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `整段损坏 JSON 或 style_tuning_v1 含非法浮点时双路径安全回落不崩溃`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val corruptMirror = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("surface_by_style_v2", "{not valid")
                    putString("style_tuning_v1", "{not valid")
                }
            }
            val corruptRaw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("corrupt-json.preferences_pb").toFile()
            }
            corruptRaw.edit { prefs ->
                prefs[stringPreferencesKey("surface_by_style_v2")] = "{not valid"
                prefs[stringPreferencesKey("style_tuning_v1")] = "{not valid"
            }
            val corruptDs = SettingsDataStore(corruptRaw, corruptMirror)
            assertTrue(corruptDs.effectSettingsSnapshot().tuningByStyleKit.isEmpty())
            assertTrue(corruptDs.effectSettings.first().tuningByStyleKit.isEmpty())

            // style_tuning_v1 已有 mio_floating（含 NaN 与未知项），不应被旧 v2 覆盖；缺失的 mio_neumorphism 仍从 v2 迁移
            val partialTuningV1 = """
                {
                  "mio_floating": {
                    "surface_opacity": {"type": "float", "value": "NaN"},
                    "surface_blur": {"type": "float", "value": 18.0},
                    "broken_key": {"type": "unknown", "value": 1}
                  }
                }
            """.trimIndent()
            val legacyV2 = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.55},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.35}
                }
            """.trimIndent()
            val partialMirror = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("style_tuning_v1", partialTuningV1)
                    putString("surface_by_style_v2", legacyV2)
                }
            }
            val partialRaw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("partial-v1-v2.preferences_pb").toFile()
            }
            partialRaw.edit { prefs ->
                prefs[stringPreferencesKey("style_tuning_v1")] = partialTuningV1
                prefs[stringPreferencesKey("surface_by_style_v2")] = legacyV2
            }
            val partialDs = SettingsDataStore(partialRaw, partialMirror)
            val expectedPartial = mapOf(
                EffectSettings.FLOATING_STYLE_KIT_ID to mapOf(
                    "surface_blur" to StyleTuningValue.FloatVal(18f),
                ),
                EffectSettings.NEUMORPHISM_STYLE_KIT_ID to mapOf(
                    "bevel_strength" to StyleTuningValue.FloatVal(0.35f),
                ),
            )
            assertEquals(expectedPartial, partialDs.effectSettingsSnapshot().tuningByStyleKit)
            assertEquals(expectedPartial, partialDs.effectSettings.first().tuningByStyleKit)

            // EffectMirror.write 收到程序内构造的 NaN / -Infinity 不得抛 JsonEncodingException，且清洗旧 surface key 空白
            val nanWritePrefs = InMemorySyncMirrorPrefs()
            val nanMirror = EffectMirror(nanWritePrefs)
            nanMirror.write(
                EffectSettings(
                    surfaceByStyleKit = mapOf(
                        " ${EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID} " to SurfacePackRecipes.Clean,
                        " ${EffectSettings.FLOATING_STYLE_KIT_ID} " to SurfacePackRecipes.Glass,
                    ),
                    tuningByStyleKit = mapOf(
                        EffectSettings.FLOATING_STYLE_KIT_ID to mapOf(
                            "bad_nan" to StyleTuningValue.FloatVal(Float.NaN),
                            "bad_neg_inf" to StyleTuningValue.FloatVal(Float.NEGATIVE_INFINITY),
                            "surface_opacity" to StyleTuningValue.FloatVal(0.6f),
                        ),
                    ),
                ),
            )
            val reopenedNanSnap = EffectMirror(nanWritePrefs).snapshot()
            assertEquals(
                mapOf(
                    EffectSettings.FLOATING_STYLE_KIT_ID to mapOf(
                        "surface_opacity" to StyleTuningValue.FloatVal(0.6f),
                    ),
                ),
                reopenedNanSnap.tuningByStyleKit,
            )
            assertEquals(setOf(EffectSettings.FLOATING_STYLE_KIT_ID), reopenedNanSnap.surfaceByStyleKit.keys)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `重置微调时兄弟条目含 1e309 或未加引号 NaN 不崩溃且保留合法兄弟风格`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val poisonSiblingJson = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.72, "blurPx": 20.0},
                  "mio_liquid_glass": {"baseKind": "LiquidGlass", "opacity": 1e309, "blurPx": NaN, "borderOpacity": NaN},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.4}
                }
            """.trimIndent()
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) { putString("surface_by_style_v2", poisonSiblingJson) }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("c1-poison-sibling.preferences_pb").toFile()
            }
            raw.edit { it[stringPreferencesKey("surface_by_style_v2")] = poisonSiblingJson }

            val ds = SettingsDataStore(raw, mirrorPrefs)
            ds.resetStyleTuning(EffectSettings.FLOATING_STYLE_KIT_ID)

            val expectedNeu = mapOf("bevel_strength" to StyleTuningValue.FloatVal(0.4f))
            assertNull(ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(expectedNeu, ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])

            // 冷重启后重读必须仍然合法可解析且 mio_floating 不复活、受损 mio_liquid_glass 不误回落 1f、mio_neumorphism 完好
            val reopened = SettingsDataStore(raw, mirrorPrefs)
            assertNull(reopened.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(reopened.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(reopened.effectSettings.first().tuningByStyleKit[EffectSettings.LIQUID_GLASS_STYLE_KIT_ID])
            assertEquals(expectedNeu, reopened.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])
            assertEquals(expectedNeu, reopened.effectSettings.first().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `旧版 updateStyleSurface 省略默认 opacity=1 和 borderOpacity=1 时往返迁移不丢失`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mirrorPrefs = InMemorySyncMirrorPrefs()
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("i1-encode-defaults.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw, mirrorPrefs)
            ds.updateStyleSurface(SurfacePackRecipes.Glass.copy(opacity = 1f))
            ds.setStyleKitId(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)
            ds.updateStyleSurface(SurfacePackRecipes.LiquidGlass.copy(opacity = 1f))

            // 确认旧版 encodeDefaults=false 落盘 JSON 确实省略了默认 1f 字段
            val persistedLegacy = raw.data.first()[stringPreferencesKey("surface_by_style_v2")].orEmpty()
            assertFalse(persistedLegacy.contains("\"opacity\""))
            assertFalse(persistedLegacy.contains("\"borderOpacity\""))

            val expectedFloating = mapOf(
                "surface_opacity" to StyleTuningValue.FloatVal(1f),
                "surface_blur" to StyleTuningValue.FloatVal(16f),
                "border_strength" to StyleTuningValue.FloatVal(1f),
            )
            val expectedLiquid = mapOf(
                "glass_opacity" to StyleTuningValue.FloatVal(1f),
                "glass_blur" to StyleTuningValue.FloatVal(22f),
                "rim_strength" to StyleTuningValue.FloatVal(1f),
            )
            val reopened = SettingsDataStore(raw, mirrorPrefs)
            assertEquals(expectedFloating, reopened.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(expectedFloating, reopened.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(expectedLiquid, reopened.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.LIQUID_GLASS_STYLE_KIT_ID])
            assertEquals(expectedLiquid, reopened.effectSettings.first().tuningByStyleKit[EffectSettings.LIQUID_GLASS_STYLE_KIT_ID])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `并发写入微调与活跃 Flow 收集共存时 EffectMirror 与 DataStore 最终状态严格一致`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mirrorPrefs = InMemorySyncMirrorPrefs()
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("i2-concurrent-writes.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw, mirrorPrefs)
            val collector = launch(Dispatchers.Default) { ds.effectSettings.collect {} }
            try {
                val jobs = (1..20).map { i ->
                    async(Dispatchers.Default) {
                        ds.setStyleTuningValue(
                            EffectSettings.FLOATING_STYLE_KIT_ID,
                            "k_$i",
                            StyleTuningValue.FloatVal(i * 0.05f),
                        )
                    }
                }
                jobs.awaitAll()
                ds.setStyleKitId(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)
                ds.setMessageAnimation(true)

                val snap = ds.effectSettingsSnapshot()
                val authoritative = ds.effectSettings.first()
                assertEquals(authoritative, snap)
                assertEquals(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID, snap.styleKitId)
                assertTrue(snap.messageAnimation)
                assertEquals(20, snap.tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID]?.size)
            } finally {
                collector.cancel()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `编辑风格 B 时全非法条目的风格 A 不会从旧 surface_by_style_v2 复活`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val allInvalidV1 = """{"mio_floating": {"surface_opacity": {"type": "float", "value": "NaN"}}}"""
            val legacyV2 = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.55},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.35}
                }
            """.trimIndent()
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("style_tuning_v1", allInvalidV1)
                    putString("surface_by_style_v2", legacyV2)
                }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("i3-no-resurrect.preferences_pb").toFile()
            }
            raw.edit { prefs ->
                prefs[stringPreferencesKey("style_tuning_v1")] = allInvalidV1
                prefs[stringPreferencesKey("surface_by_style_v2")] = legacyV2
            }

            val ds = SettingsDataStore(raw, mirrorPrefs)
            ds.setStyleTuningValue(
                EffectSettings.NEUMORPHISM_STYLE_KIT_ID,
                "bevel_strength",
                StyleTuningValue.FloatVal(0.6f),
            )
            assertNull(ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(
                mapOf("bevel_strength" to StyleTuningValue.FloatVal(0.6f)),
                ds.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID],
            )

            val reopened = SettingsDataStore(raw, mirrorPrefs)
            assertNull(reopened.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(reopened.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(
                mapOf("bevel_strength" to StyleTuningValue.FloatVal(0.6f)),
                reopened.effectSettings.first().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID],
            )
        } finally {
            scope.cancel()
        }
    }

    private class InMemorySyncMirrorPrefs : SyncMirrorPrefs {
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
}
