package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// name 决定落地文件：<filesDir>/datastore/voice_profiles.preferences_pb
private val Context.voiceProfilesDataStore: DataStore<Preferences> by preferencesDataStore(name = "voice_profiles")

/**
 * 语音配置列表的持久化（DataStore，单键存 JSON 数组）。
 *
 * ## 为什么用 JSON 数组而不是主库表
 *
 * 按 docs-rules 存储五档判据树，这确实是「真相」数据（丢了就是丢用户配置）。但判据树的
 * 第一层选「结构化/要事务/要关系查询 → 主库」，而语音配置**三条都不满足**：
 * 条数是个位数量级、没有跨表关系、没有并发事务需求。
 *
 * 进主库的唯一代价却是**一次 v43→v44 清库**——为几张配置清掉用户全部聊天记录，
 * 收益比明显不成立。故走独立 DataStore 文件：**零 schema 变更、零数据丢失**。
 * 将来语音配置真长到需要关系查询（比如「按模型筛选」「统计用量」），再迁移进主库不迟。
 *
 * ## 手写 JSON 而不是 @Serializable
 *
 * `VoiceProfile` 在 `core:model`，而 `core:model` 的序列化策略是**手写**（见 CustomTheme 等）：
 * 领域模型不为存储层引入序列化注解，读写规则留在数据层。代价是这里多几十行，
 * 收益是模型类保持纯数据、未来换存储介质不动模型。
 *
 * ## 容错
 *
 * 单条解析失败 → **跳过该条**而不是整个列表炸掉：用户配了三条、其中一条被手工改坏，
 * 不该导致整页空白。这是「派生可恢复」与「真相不可丢」之间的折中——保留能读的。
 */
class VoiceProfilesDataStore(private val context: Context) {

    private val keyProfiles = stringPreferencesKey("profiles_json")

    private val json = Json { ignoreUnknownKeys = true }

    val profiles: Flow<List<VoiceProfile>> = context.voiceProfilesDataStore.data.map { prefs ->
        decode(prefs[keyProfiles] ?: "[]")
    }

    /** 整体覆盖写入（列表编辑一律走这个口，不做单条 upsert——条数少，整体写更简单也更快）。 */
    suspend fun save(profiles: List<VoiceProfile>) {
        context.voiceProfilesDataStore.edit { prefs ->
            prefs[keyProfiles] = encode(profiles)
        }
    }

    // ---- 编解码（internal 供单测直接打） ----

    internal fun encode(profiles: List<VoiceProfile>): String = buildJsonArray {
        profiles.forEach { p ->
            add(
                buildJsonObject {
                    put("id", p.id)
                    put("name", p.name)
                    put("kind", p.kind.name)
                    put("protocol", p.protocol.name)
                    put("baseUrl", p.baseUrl)
                    put("apiKey", p.apiKey)
                    put("path", p.path)
                    put("model", p.model)
                    put("voice", p.voice)
                    put("format", p.format)
                    put("maxCharsPerSegment", p.maxCharsPerSegment)
                },
            )
        }
    }.toString()

    internal fun decode(raw: String): List<VoiceProfile> {
        val array = runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching { element.jsonObject.toProfile() }.getOrNull()
        }
    }

    private fun JsonObject.toProfile(): VoiceProfile = VoiceProfile(
        id = str("id") ?: error("缺 id"),
        name = str("name").orEmpty(),
        kind = runCatching { VoiceKind.valueOf(str("kind").orEmpty()) }.getOrDefault(VoiceKind.TTS),
        // 旧数据没有 protocol 键 ⇒ 回落默认（OpenAI 兼容），保证老配置照旧能跑
        protocol = runCatching { VoiceProtocol.valueOf(str("protocol").orEmpty()) }
            .getOrDefault(VoiceProtocol.DEFAULT),
        baseUrl = str("baseUrl").orEmpty(),
        apiKey = str("apiKey").orEmpty(),
        path = str("path").orEmpty(),
        model = str("model").orEmpty(),
        voice = str("voice").orEmpty(),
        format = str("format")?.takeIf { it.isNotBlank() } ?: VoiceProfile.DEFAULT_FORMAT,
        maxCharsPerSegment = intOr("maxCharsPerSegment") ?: VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT,
    )

    private fun JsonObject.str(key: String): String? =
        this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    private fun JsonObject.intOr(key: String): Int? =
        this[key]?.let { runCatching { it.jsonPrimitive.int }.getOrNull() }
}
