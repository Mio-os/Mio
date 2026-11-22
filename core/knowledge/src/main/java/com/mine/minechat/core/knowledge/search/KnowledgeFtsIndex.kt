package com.mine.minechat.core.knowledge.search

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.WeakHashMap

// 知识库 FTS4 辅助全文索引 + CJK 精确子串召回（免升库版、零破坏性清库）：
// Android 系统 SQLite 全版本原生内置 FTS4（unicode61）；通过 onOpen / 懒初始化建虚表与触发器，
// 查询时内联 JOIN knowledge_chunk 杜绝级联删除脏行。
internal object KnowledgeFtsIndex {

    private val initializedDbs = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<SupportSQLiteDatabase, Boolean>()))

    fun callback(): RoomDatabase.Callback = object : RoomDatabase.Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            runCatching { ensureSchema(db) }
        }
    }

    fun ensureSchema(db: SupportSQLiteDatabase) {
        if (!initializedDbs.add(db)) return
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_chunk_fts
                USING fts4(chunk_id, kb_id, text, tokenize=unicode61, notindexed=chunk_id, notindexed=kb_id)
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_ai
                AFTER INSERT ON knowledge_chunk BEGIN
                    INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                    VALUES (new.id, new.kb_id, new.text);
                END
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_ad
                AFTER DELETE ON knowledge_chunk BEGIN
                    DELETE FROM knowledge_chunk_fts WHERE chunk_id = old.id;
                END
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_au
                AFTER UPDATE OF text ON knowledge_chunk BEGIN
                    DELETE FROM knowledge_chunk_fts WHERE chunk_id = old.id;
                    INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                    VALUES (new.id, new.kb_id, new.text);
                END
                """.trimIndent(),
            )
            // 存量库一次性回填（幂等：FTS 表为空且原表非空时回填）
            db.execSQL(
                """
                INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                SELECT id, kb_id, text FROM knowledge_chunk
                WHERE NOT EXISTS (SELECT 1 FROM knowledge_chunk_fts LIMIT 1)
                """.trimIndent(),
            )
        }.onFailure {
            initializedDbs.remove(db)
        }
    }

    // 混合词法召回：FTS4（英文/标识符）+ CJK 精确子串（中文/日韩专有名词）。任何 SQLite 异常降级空列表不阻断检索。
    suspend fun search(
        db: KnowledgeDatabase,
        kbId: String,
        query: String,
        limit: Int,
    ): List<Pair<String, Float>> = withContext(Dispatchers.IO) {
        if (limit <= 0 || query.isBlank()) return@withContext emptyList()
        val terms = HybridFusion.extractTerms(query)
        if (terms.isEmpty) return@withContext emptyList()
        val sqlite = runCatching { db.openHelper.writableDatabase }.getOrNull() ?: return@withContext emptyList()
        ensureSchema(sqlite)

        val scores = LinkedHashMap<String, Float>()
        if (terms.ftsTokens.isNotEmpty()) {
            queryFts4(sqlite, kbId, terms.ftsTokens, limit).forEach { (id, s) ->
                scores[id] = (scores[id] ?: 0f) + s
            }
        }
        if (terms.cjkTerms.isNotEmpty()) {
            queryCjkLike(sqlite, kbId, terms.cjkTerms, limit).forEach { (id, s) ->
                scores[id] = (scores[id] ?: 0f) + s
            }
        }
        scores.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
    }

    private fun queryFts4(
        db: SupportSQLiteDatabase,
        kbId: String,
        tokens: List<String>,
        limit: Int,
    ): List<Pair<String, Float>> = runCatching {
        val matchExpr = tokens.joinToString(" OR ") { tok ->
            "\"" + tok.replace("\"", "\"\"") + "\""
        }
        val sql = """
            SELECT c.id, c.text
            FROM knowledge_chunk_fts
            JOIN knowledge_chunk c ON c.id = knowledge_chunk_fts.chunk_id
            WHERE c.kb_id = ? AND knowledge_chunk_fts.text MATCH ?
            LIMIT ?
        """.trimIndent()
        val lowerTokens = tokens.map { it.lowercase() }
        val out = mutableListOf<Pair<String, Float>>()
        db.query(sql, arrayOf<Any>(kbId, matchExpr, limit * 2)).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val text = cursor.getString(1).lowercase()
                var matched = 0
                var hits = 0
                for (t in lowerTokens) {
                    val c = countOccurrences(text, t)
                    if (c > 0) {
                        matched++
                        hits += minOf(c, 5)
                    }
                }
                val score = if (matched > 0) matched * 2f + hits * 0.25f else 1f
                out += id to score
            }
        }
        out.sortedByDescending { it.second }.take(limit)
    }.getOrDefault(emptyList())

    private fun queryCjkLike(
        db: SupportSQLiteDatabase,
        kbId: String,
        terms: List<String>,
        limit: Int,
    ): List<Pair<String, Float>> = runCatching {
        val whereClause = terms.joinToString(" OR ") { "text LIKE ? ESCAPE '\\'" }
        val args = Array<Any>(terms.size + 2) { idx ->
            when {
                idx == 0 -> kbId
                idx <= terms.size -> "%" + escapeLike(terms[idx - 1]) + "%"
                else -> limit * 2
            }
        }
        val sql = "SELECT id, text FROM knowledge_chunk WHERE kb_id = ? AND ($whereClause) LIMIT ?"
        val out = mutableListOf<Pair<String, Float>>()
        db.query(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val text = cursor.getString(1)
                var matchedTerms = 0
                var totalHits = 0
                for (t in terms) {
                    val c = countOccurrences(text, t)
                    if (c > 0) {
                        matchedTerms++
                        totalHits += minOf(c, 5)
                    }
                }
                if (matchedTerms > 0) {
                    out += id to (matchedTerms * 2f + totalHits * 0.25f)
                }
            }
        }
        out.sortedByDescending { it.second }.take(limit)
    }.getOrDefault(emptyList())

    private fun escapeLike(s: String): String =
        s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun countOccurrences(text: String, term: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val idx = text.indexOf(term, from)
            if (idx < 0) return count
            count++
            from = idx + term.length
        }
    }
}
