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
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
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
    fun `T6_老存档残留surface_by_style_v2与mio_classic读取静默安全忽略且写盘不再写出旧键`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val legacySurfaceJson = """
                {
                  "mio_classic": {"baseKind": "Glass", "opacity": 0.65, "blurPx": 12.0, "borderOpacity": 0.3},
                  "mio_floating": {"baseKind": "Glass", "opacity": 0.72, "blurPx": 20.0, "borderOpacity": 0.5},
                  "mio_corrupt_entry": "{broken"
                }
            """.trimIndent()
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("style_kit_id", "mio_classic")
                    putString("surface_by_style_v2", legacySurfaceJson)
                }
            }
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("t6-legacy-ignored.preferences_pb").toFile()
            }
            raw.edit { prefs ->
                prefs[stringPreferencesKey("style_kit_id")] = "mio_classic"
                prefs[stringPreferencesKey("surface_by_style_v2")] = legacySurfaceJson
            }

            val ds = SettingsDataStore(raw, mirrorPrefs)

            // 读取零崩溃：遗留 surface_by_style_v2 被安全忽略，不产生旧表面迁移脏状态
            val snap = ds.effectSettingsSnapshot()
            assertEquals("mio_classic", snap.styleKitId)
            assertTrue(snap.tuningByStyleKit.isEmpty())

            val loaded = ds.effectSettings.first()
            assertEquals("mio_classic", loaded.styleKitId)
            assertTrue(loaded.tuningByStyleKit.isEmpty())

            // 写入新值后，全新 Mirror 中绝不再写出旧 surface_by_style_v2 键
            val freshMirror = InMemorySyncMirrorPrefs()
            val dsFresh = SettingsDataStore(raw, freshMirror)
            dsFresh.setStyleKitId("mio_liquid_glass")
            dsFresh.setStyleTuningValue("mio_liquid_glass", "glass_opacity", StyleTuningValue.FloatVal(0.75f))
            assertNull(freshMirror.getString(UI_STARTUP_MIRROR_FILE, "surface_by_style_v2", null))
            assertEquals("mio_liquid_glass", dsFresh.effectSettingsSnapshot().styleKitId)
            assertEquals(
                StyleTuningValue.FloatVal(0.75f),
                dsFresh.effectSettingsSnapshot().tuningByStyleKit["mio_liquid_glass"]?.get("glass_opacity"),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `默认EffectSettings的styleKitId为空串且无具体风格耦合`() {
        val defaults = EffectSettings()
        assertEquals("", defaults.styleKitId)
        assertTrue(defaults.tuningByStyleKit.isEmpty())
    }

    @Test
    fun `写微调值与重置后不启动Flow收集立即同步刷新EffectMirror快照且过滤非有限浮点`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mirrorPrefs = InMemorySyncMirrorPrefs()
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("immediate-mirror.preferences_pb").toFile()
            }
            val ds = SettingsDataStore(raw, mirrorPrefs)

            ds.setStyleTuningValue("pack_alpha", "surface_opacity", StyleTuningValue.FloatVal(0.8f))
            ds.setStyleTuningValue("pack_alpha", "enable_bloom", StyleTuningValue.BoolVal(true))
            ds.setStyleTuningValue("pack_alpha", "preset_tag", StyleTuningValue.TextVal("frosted"))
            ds.setStyleTuningValue("pack_alpha", "bad_nan", StyleTuningValue.FloatVal(Float.NaN))
            ds.setStyleTuningValue("pack_alpha", "bad_inf", StyleTuningValue.FloatVal(Float.POSITIVE_INFINITY))
            ds.setStyleTuningValue("pack_alpha", "bad_neg_inf", StyleTuningValue.FloatVal(Float.NEGATIVE_INFINITY))

            val expectedAlpha = mapOf(
                "surface_opacity" to StyleTuningValue.FloatVal(0.8f),
                "enable_bloom" to StyleTuningValue.BoolVal(true),
                "preset_tag" to StyleTuningValue.TextVal("frosted"),
            )
            assertEquals(expectedAlpha, ds.effectSettingsSnapshot().tuningByStyleKit["pack_alpha"])
            assertEquals(expectedAlpha, EffectMirror(mirrorPrefs).snapshot().tuningByStyleKit["pack_alpha"])

            ds.setStyleKitId("pack_beta")
            assertEquals("pack_beta", ds.effectSettingsSnapshot().styleKitId)
            ds.setSidebarMode(SidebarMode.Push)
            assertEquals(SidebarMode.Push, ds.effectSettingsSnapshot().sidebarMode)

            ds.resetStyleTuning("pack_alpha")
            assertNull(ds.effectSettingsSnapshot().tuningByStyleKit["pack_alpha"])
            assertNull(EffectMirror(mirrorPrefs).snapshot().tuningByStyleKit["pack_alpha"])
            assertNull(ds.effectSettings.first().tuningByStyleKit["pack_alpha"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `整段损坏JSON或style_tuning_v1含非法浮点与字符串强转时双路径安全回落不崩溃`() = runBlocking {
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

            val partialTuningV1 = """
                {
                  "pack_alpha": {
                    "surface_opacity": {"type": "float", "value": "NaN"},
                    "string_float": {"type": "float", "value": "0.5"},
                    "string_bool": {"type": "bool", "value": "true"},
                    "surface_blur": {"type": "float", "value": 18.0},
                    "broken_key": {"type": "unknown", "value": 1}
                  }
                }
            """.trimIndent()
            val partialMirror = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putString("style_tuning_v1", partialTuningV1)
                }
            }
            val partialRaw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("partial-v1.preferences_pb").toFile()
            }
            partialRaw.edit { prefs ->
                prefs[stringPreferencesKey("style_tuning_v1")] = partialTuningV1
            }
            val partialDs = SettingsDataStore(partialRaw, partialMirror)
            val expectedPartial = mapOf(
                "pack_alpha" to mapOf(
                    "surface_blur" to StyleTuningValue.FloatVal(18f),
                ),
            )
            assertEquals(expectedPartial, partialDs.effectSettingsSnapshot().tuningByStyleKit)
            assertEquals(expectedPartial, partialDs.effectSettings.first().tuningByStyleKit)

            // EffectMirror.write 收到程序内构造的 NaN / -Infinity 不得抛 JsonEncodingException
            val nanWritePrefs = InMemorySyncMirrorPrefs()
            val nanMirror = EffectMirror(nanWritePrefs)
            nanMirror.write(
                EffectSettings(
                    tuningByStyleKit = mapOf(
                        "pack_alpha" to mapOf(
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
                    "pack_alpha" to mapOf(
                        "surface_opacity" to StyleTuningValue.FloatVal(0.6f),
                    ),
                ),
                reopenedNanSnap.tuningByStyleKit,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `并发写入微调与活跃Flow收集共存时EffectMirror与DataStore最终状态严格一致`() = runBlocking {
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
                            "pack_alpha",
                            "k_$i",
                            StyleTuningValue.FloatVal(i * 0.05f),
                        )
                    }
                }
                jobs.awaitAll()
                val snap = ds.effectSettingsSnapshot()
                val authoritative = ds.effectSettings.first()
                assertEquals(authoritative, snap)
                assertEquals(20, snap.tuningByStyleKit["pack_alpha"]?.size)
            } finally {
                collector.cancel()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `版本护栏确定性拦截滞后旧流覆写Mirror且冷启0L流能修复空Mirror`() = runBlocking {
        val storeA = ScriptedPreferencesDataStore()
        val mirrorPrefsA = InMemorySyncMirrorPrefs()
        val dsA = SettingsDataStore(storeA, mirrorPrefsA)
        dsA.setSidebarMode(SidebarMode.Push)
        assertEquals(SidebarMode.Push, dsA.effectSettingsSnapshot().sidebarMode)

        storeA.enqueueEmission(preferencesOf(stringPreferencesKey("sidebar_mode") to SidebarMode.Overlay.name))
        val staleEmitted = dsA.effectSettings.first()
        assertEquals(SidebarMode.Overlay, staleEmitted.sidebarMode)
        assertEquals(SidebarMode.Push, dsA.effectSettingsSnapshot().sidebarMode)
        assertEquals(SidebarMode.Push, EffectMirror(mirrorPrefsA).snapshot().sidebarMode)

        val storeB = ScriptedPreferencesDataStore()
        val mirrorPrefsB = InMemorySyncMirrorPrefs()
        val dsB = SettingsDataStore(storeB, mirrorPrefsB)
        assertEquals(SidebarMode.Overlay, dsB.effectSettingsSnapshot().sidebarMode)

        storeB.enqueueEmission(preferencesOf(stringPreferencesKey("sidebar_mode") to SidebarMode.Push.name))
        val coldEmitted = dsB.effectSettings.first()
        assertEquals(SidebarMode.Push, coldEmitted.sidebarMode)
        assertEquals(SidebarMode.Push, dsB.effectSettingsSnapshot().sidebarMode)
        assertEquals(SidebarMode.Push, EffectMirror(mirrorPrefsB).snapshot().sidebarMode)
    }

    @Test
    fun `T8_002CleanBreak残留旧全局特效与气泡键静默忽略零崩溃且各OS调参严格隔离`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val raw = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("t8-clean-break.preferences_pb").toFile()
            }
            // 磁盘写入 0.0.1 遗留全局键
            raw.edit { prefs ->
                prefs[booleanPreferencesKey("avatar_surge")] = false
                prefs[booleanPreferencesKey("message_animation")] = true
                prefs[booleanPreferencesKey("scroll_bounce")] = true
                prefs[booleanPreferencesKey("message_bubble")] = false
            }
            val mirrorPrefs = InMemorySyncMirrorPrefs().apply {
                edit(UI_STARTUP_MIRROR_FILE, commit = true) {
                    putBoolean("avatar_surge", false)
                    putBoolean("message_animation", true)
                    putBoolean("scroll_bounce", true)
                    putBoolean("message_bubble", false)
                }
            }
            val settingsDs = SettingsDataStore(raw, mirrorPrefs)
            val prefDs = PreferenceSettingsDataStore(raw, mirrorPrefs)

            // 零崩溃读取，且旧键绝不自动搬运至 tuningByStyleKit
            assertTrue(settingsDs.effectSettingsSnapshot().tuningByStyleKit.isEmpty())
            assertTrue(settingsDs.effectSettings.first().tuningByStyleKit.isEmpty())
            assertTrue(prefDs.preferenceSettingsSnapshot().markdown)
            assertTrue(prefDs.preferenceSettings.first().markdown)

            // OS A 切换自治设置仅落入 OS A，与 OS B 严格隔离
            settingsDs.setStyleTuningValue("os_alpha", "show_message_bubble", StyleTuningValue.BoolVal(false))
            settingsDs.setStyleTuningValue("os_alpha", "scroll_bounce", StyleTuningValue.BoolVal(true))
            val persisted = settingsDs.effectSettings.first()
            assertEquals(
                StyleTuningValue.BoolVal(false),
                persisted.tuningByStyleKit["os_alpha"]?.get("show_message_bubble"),
            )
            assertEquals(
                StyleTuningValue.BoolVal(true),
                persisted.tuningByStyleKit["os_alpha"]?.get("scroll_bounce"),
            )
            assertNull(persisted.tuningByStyleKit["os_beta"])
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
