package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebSearchConfigTest {
    @Test
    fun `标准搜索配置可无损往返编解码并忽略未知字段`() {
        val raw = """{"services":[{"id":"b","toolName":"brave_search","displayName":"Brave","connection":{"engine":"BRAVE","apiKey":"kept"},"enabled":true}],"unknown":1}"""
        val config = decodeWebSearchSettings(raw)
        assertEquals(config, decodeWebSearchSettings(Json.encodeToString(config)))
        assertEquals(listOf("brave_search"), config.available.map { it.toolName })
        assertEquals("kept", config.services.single().connection.apiKey)
        assertTrue(decodeWebSearchSettings(null).services.isEmpty())
        assertTrue(decodeWebSearchSettings("not-json").services.isEmpty())
    }

    @Test
    fun `save 拦截非法实例地址并在合法边界自动裁剪落盘`() = runTest {
        val dao = InMemoryServerSettingDao()
        val repo = WebSearchSettingsRepositoryImpl(dao)

        // 反例：SearXNG 各类非法 URL 均抛 IllegalArgumentException 且零落盘
        val badSearx = listOf(
            "" to "请填写 SearXNG 实例地址",
            "   " to "请填写 SearXNG 实例地址",
            "invalid-url" to "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            "ftp://searx.example.com" to "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
            "https://a b.com" to "SearXNG 实例地址 格式无效：不能包含空格或换行",
        )
        for ((idx, pair) in badSearx.withIndex()) {
            val (badUrl, expected) = pair
            val err = assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking {
                    repo.save(
                        WebSearchService(
                            id = "bad-$idx",
                            toolName = "searx_bad_$idx",
                            displayName = "测试SearXNG",
                            connection = WebSearchConnection(WebSearchEngine.SEARXNG, instanceUrl = badUrl),
                        ),
                        creating = true,
                    )
                }
            }
            assertEquals(expected, err.message)
        }
        // 反例：非 SEARXNG 引擎传入非空非法 URL 同样拦截
        val badZhipu = assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                repo.save(
                    WebSearchService(
                        id = "bad-zhipu",
                        toolName = "zhipu_bad",
                        displayName = "智谱",
                        connection = WebSearchConnection(WebSearchEngine.ZHIPU, instanceUrl = "invalid-url"),
                    ),
                    creating = true,
                )
            }
        }
        assertTrue(badZhipu.message!!.contains("搜索引擎实例地址 格式无效"))
        assertTrue(repo.settings.first().services.isEmpty())

        // 正例：合法带首尾空白的 SEARXNG URL 裁剪落盘 + ZHIPU 空 instanceUrl 正常保存
        repo.save(
            WebSearchService(
                id = "ok-searx",
                toolName = "searx_ok",
                displayName = "测试SearXNG",
                connection = WebSearchConnection(WebSearchEngine.SEARXNG, instanceUrl = "  https://searx.example.com  "),
            ),
            creating = true,
        )
        repo.save(
            WebSearchService(
                id = "ok-zhipu",
                toolName = "zhipu_ok",
                displayName = "智谱搜索",
                connection = WebSearchConnection(WebSearchEngine.ZHIPU, apiKey = "k", instanceUrl = "   "),
            ),
            creating = true,
        )
        val saved = repo.settings.first().services
        assertEquals(2, saved.size)
        assertEquals("https://searx.example.com", saved.first { it.id == "ok-searx" }.connection.instanceUrl)
        assertEquals("", saved.first { it.id == "ok-zhipu" }.connection.instanceUrl)
    }

    private class InMemoryServerSettingDao : ServerSettingDao {
        private val store = MutableStateFlow<Map<Pair<String, String>, ServerSettingEntity>>(emptyMap())

        override fun observeNamespace(namespace: String): Flow<List<ServerSettingEntity>> =
            store.map { map -> map.values.filter { it.namespace == namespace }.sortedBy { it.key } }

        override suspend fun getNamespace(namespace: String): List<ServerSettingEntity> =
            store.value.values.filter { it.namespace == namespace }.sortedBy { it.key }

        override fun observeValue(namespace: String, key: String): Flow<String?> =
            store.map { it[namespace to key]?.value }

        override suspend fun getValue(namespace: String, key: String): String? =
            store.value[namespace to key]?.value

        override suspend fun upsert(entity: ServerSettingEntity) {
            store.value = store.value + ((entity.namespace to entity.key) to entity)
        }

        override suspend fun delete(namespace: String, key: String) {
            store.value = store.value - (namespace to key)
        }
    }
}
