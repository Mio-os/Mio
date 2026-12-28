package com.mine.mio.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipes
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StyleTuningDataStoreTest {
    @TempDir
    lateinit var directory: Path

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
            ds.setStyleTuningValue(EffectSettings.FLOATING_STYLE_KIT_ID, "surface_opacity", StyleTuningValue.FloatVal(0.8f))
            ds.setStyleTuningValue(EffectSettings.FLOATING_STYLE_KIT_ID, "enable_bloom", StyleTuningValue.BoolVal(true))
            ds.setStyleTuningValue(EffectSettings.FLOATING_STYLE_KIT_ID, "preset_tag", StyleTuningValue.TextVal("frosted"))
            // 非有限浮点必须静默忽略且不崩溃、不污染已有键值
            ds.setStyleTuningValue(EffectSettings.FLOATING_STYLE_KIT_ID, "bad_nan", StyleTuningValue.FloatVal(Float.NaN))
            ds.setStyleTuningValue(EffectSettings.FLOATING_STYLE_KIT_ID, "bad_inf", StyleTuningValue.FloatVal(Float.POSITIVE_INFINITY))
            ds.setStyleTuningValue(EffectSettings.FLOATING_STYLE_KIT_ID, "bad_neg_inf", StyleTuningValue.FloatVal(Float.NEGATIVE_INFINITY))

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
    @Suppress("DEPRECATION")
    fun `整段损坏 JSON 或 style_tuning_v1 含非法浮点与字符串强转时双路径安全回落不崩溃`() = runBlocking {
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

            // style_tuning_v1 已有 mio_floating（含 NaN、字符串 "0.5" 伪浮点与未知项）：
            // 拒绝把 "0.5" 强转为 FloatVal，且不被旧 v2 覆盖；缺失的 mio_neumorphism 仍从 v2 迁移
            val partialTuningV1 = """
                {
                  "mio_floating": {
                    "surface_opacity": {"type": "float", "value": "NaN"},
                    "string_float": {"type": "float", "value": "0.5"},
                    "string_bool": {"type": "bool", "value": "true"},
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
    @Suppress("DEPRECATION")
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
                val snap = ds.effectSettingsSnapshot()
                val authoritative = ds.effectSettings.first()
                assertEquals(authoritative, snap)
                assertEquals(20, snap.tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID]?.size)
            } finally {
                collector.cancel()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `版本护栏确定性拦截滞后旧流覆写 Mirror 且冷启 0L 流能修复空 Mirror`() = runBlocking {
        // (a) 提交 ver=1L 写入刷新 Mirror 后，滞后投递 ver=0L 旧快照不得把 Mirror 覆写回 false
        val storeA = ScriptedPreferencesDataStore()
        val mirrorPrefsA = InMemorySyncMirrorPrefs()
        val dsA = SettingsDataStore(storeA, mirrorPrefsA)
        dsA.setMessageAnimation(true)
        assertTrue(dsA.effectSettingsSnapshot().messageAnimation)

        storeA.enqueueEmission(preferencesOf(booleanPreferencesKey("message_animation") to false))
        val staleEmitted = dsA.effectSettings.first()
        assertFalse(staleEmitted.messageAnimation)
        assertTrue(dsA.effectSettingsSnapshot().messageAnimation)
        assertTrue(EffectMirror(mirrorPrefsA).snapshot().messageAnimation)

        // (b) 冷启无写入、空 Mirror 场景下，收到 ver=0L 流发射必须同步修复 Mirror（锁死 lastMirroredEffectVer = -1L 边界）
        val storeB = ScriptedPreferencesDataStore()
        val mirrorPrefsB = InMemorySyncMirrorPrefs()
        val dsB = SettingsDataStore(storeB, mirrorPrefsB)
        assertFalse(dsB.effectSettingsSnapshot().messageAnimation)

        storeB.enqueueEmission(preferencesOf(booleanPreferencesKey("message_animation") to true))
        val coldEmitted = dsB.effectSettings.first()
        assertTrue(coldEmitted.messageAnimation)
        assertTrue(dsB.effectSettingsSnapshot().messageAnimation)
        assertTrue(EffectMirror(mirrorPrefsB).snapshot().messageAnimation)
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

    @Test
    fun `非微调写入或首次收集 Flow 后冷重启 Mirror 不会从旧 surface_by_style_v2 复活全非法风格 A`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val allInvalidV1 = """{"mio_floating": {"surface_opacity": {"type": "float", "value": "NaN"}}}"""
            val legacyV2 = """
                {
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.55},
                  "mio_neumorphism": {"baseKind": "Monolith", "borderOpacity": 0.35}
                }
            """.trimIndent()
            val expectedNeu = mapOf("bevel_strength" to StyleTuningValue.FloatVal(0.35f))

            // 场景 A：仅触发非微调写操作（setAvatarSurge + setStyleKitId），冷重启后 Mirror 不得复活 mio_floating
            val mirrorA = InMemorySyncMirrorPrefs()
            val rawA = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("authoritative-non-tuning-write.preferences_pb").toFile()
            }
            rawA.edit { prefs ->
                prefs[stringPreferencesKey("style_tuning_v1")] = allInvalidV1
                prefs[stringPreferencesKey("surface_by_style_v2")] = legacyV2
            }
            val dsA = SettingsDataStore(rawA, mirrorA)
            dsA.setAvatarSurge(false)
            dsA.setStyleKitId(EffectSettings.LIQUID_GLASS_STYLE_KIT_ID)

            val reopenedA = SettingsDataStore(rawA, mirrorA)
            assertNull(reopenedA.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(reopenedA.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(expectedNeu, reopenedA.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])
            assertEquals(expectedNeu, reopenedA.effectSettings.first().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])

            // 场景 B：零写入，仅冷启收集一次 effectSettings.first() 同步镜像后冷重启，Mirror 同样不得复活 mio_floating
            val mirrorB = InMemorySyncMirrorPrefs()
            val rawB = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("authoritative-first-collect.preferences_pb").toFile()
            }
            rawB.edit { prefs ->
                prefs[stringPreferencesKey("style_tuning_v1")] = allInvalidV1
                prefs[stringPreferencesKey("surface_by_style_v2")] = legacyV2
            }
            val dsB = SettingsDataStore(rawB, mirrorB)
            assertNull(dsB.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])

            val reopenedB = SettingsDataStore(rawB, mirrorB)
            assertNull(reopenedB.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertNull(reopenedB.effectSettings.first().tuningByStyleKit[EffectSettings.FLOATING_STYLE_KIT_ID])
            assertEquals(expectedNeu, reopenedB.effectSettingsSnapshot().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])
            assertEquals(expectedNeu, reopenedB.effectSettings.first().tuningByStyleKit[EffectSettings.NEUMORPHISM_STYLE_KIT_ID])
        } finally {
            scope.cancel()
        }
    }

    private class ScriptedPreferencesDataStore(
        initial: Preferences = emptyPreferences(),
    ) : DataStore<Preferences> {
        private var current: Preferences = initial
        private val emissions = Channel<Preferences>(Channel.UNLIMITED)

        override val data: Flow<Preferences> = emissions.receiveAsFlow()

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(current)
            current = next
            return next
        }

        fun enqueueEmission(prefs: Preferences) {
            check(emissions.trySend(prefs).isSuccess)
        }
    }
}
