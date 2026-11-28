package com.mine.mio.core.knowledge.search

import androidx.room.RoomDatabase
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.WeakHashMap

// 知识库 FTS4 辅助全文索引 + CJK 精确子串召回（跨平台 Room KMP SQLiteConnection 实现）：
// Android / Windows / Linux 共享 BundledSQLiteDriver 原生内置 FTS4（unicode61）；
// 通过 onOpen / 懒初始化建虚表与触发器，查询时内联 JOIN knowledge_chunk 杜绝级联删除脏行。
internal object KnowledgeFtsIndex {

    private val initializedDbs = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<KnowledgeDatabase, Boolean>()))

    fun callback(): RoomDatabase.Callback = object : RoomDatabase.Callback() {
        override fun onOpen(connection: SQLiteConnection) {
            runCatching { ensureSchema(connection) }
        }
    }

    fun ensureSchema(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_chunk_fts
            USING fts4(chunk_id, kb_id, text, tokenize=unicode61, notindexed=chunk_id, notindexed=kb_id)
            """.trimIndent(),
        )
        connection.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_ai
            AFTER INSERT ON knowledge_chunk BEGIN
                INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                VALUES (new.id, new.kb_id, new.text);
            END
            """.trimIndent(),
        )
        connection.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_ad
            AFTER DELETE ON knowledge_chunk BEGIN
                DELETE FROM knowledge_chunk_fts WHERE chunk_id = old.id;
            END
            """.trimIndent(),
        )
        connection.execSQL(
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
        connection.execSQL(
            """
            INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
            SELECT id, kb_id, text FROM knowledge_chunk
            WHERE NOT EXISTS (SELECT 1 FROM knowledge_chunk_fts LIMIT 1)
            """.trimIndent(),
        )
    }

    private suspend fun ensureInitialized(db: KnowledgeDatabase) {
        if (!initializedDbs.add(db)) return
        runCatching {
            db.useWriterConnection { conn ->
                conn.usePrepared(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_chunk_fts
                    USING fts4(chunk_id, kb_id, text, tokenize=unicode61, notindexed=chunk_id, notindexed=kb_id)
                    """.trimIndent(),
                ) { it.step() }
                conn.usePrepared(
                    """
                    CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_ai
                    AFTER INSERT ON knowledge_chunk BEGIN
                        INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                        VALUES (new.id, new.kb_id, new.text);
                    END
                    """.trimIndent(),
                ) { it.step() }
                conn.usePrepared(
                    """
                    CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_ad
                    AFTER DELETE ON knowledge_chunk BEGIN
                        DELETE FROM knowledge_chunk_fts WHERE chunk_id = old.id;
                    END
                    """.trimIndent(),
                ) { it.step() }
                conn.usePrepared(
                    """
                    CREATE TRIGGER IF NOT EXISTS knowledge_chunk_fts_au
                    AFTER UPDATE OF text ON knowledge_chunk BEGIN
                        DELETE FROM knowledge_chunk_fts WHERE chunk_id = old.id;
                        INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                        VALUES (new.id, new.kb_id, new.text);
                    END
                    """.trimIndent(),
                ) { it.step() }
                conn.usePrepared(
                    """
                    INSERT INTO knowledge_chunk_fts(chunk_id, kb_id, text)
                    SELECT id, kb_id, text FROM knowledge_chunk
                    WHERE NOT EXISTS (SELECT 1 FROM knowledge_chunk_fts LIMIT 1)
                    """.trimIndent(),
                ) { it.step() }
            }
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
        ensureInitialized(db)

        val scores = LinkedHashMap<String, Float>()
        if (terms.ftsTokens.isNotEmpty()) {
            queryFts4(db, kbId, terms.ftsTokens, limit).forEach { (id, s) ->
                scores[id] = (scores[id] ?: 0f) + s
            }
        }
        if (terms.cjkTerms.isNotEmpty()) {
            queryCjkLike(db, kbId, terms.cjkTerms, limit).forEach { (id, s) ->
                scores[id] = (scores[id] ?: 0f) + s
            }
        }
        scores.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
    }

    private suspend fun queryFts4(
        db: KnowledgeDatabase,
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
        db.useReaderConnection { conn ->
            conn.usePrepared(sql) { stmt ->
                stmt.bindText(1, kbId)
                stmt.bindText(2, matchExpr)
                stmt.bindLong(3, (limit * 2).toLong())
                val out = mutableListOf<Pair<String, Float>>()
                while (stmt.step()) {
                    val id = stmt.getText(0)
                    val text = stmt.getText(1).lowercase()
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
                out.sortedByDescending { it.second }.take(limit)
            }
        }
    }.getOrDefault(emptyList())

    private suspend fun queryCjkLike(
        db: KnowledgeDatabase,
        kbId: String,
        terms: List<String>,
        limit: Int,
    ): List<Pair<String, Float>> = runCatching {
        val whereClause = terms.joinToString(" OR ") { "text LIKE ? ESCAPE '\\'" }
        val sql = "SELECT id, text FROM knowledge_chunk WHERE kb_id = ? AND ($whereClause) LIMIT ?"
        db.useReaderConnection { conn ->
            conn.usePrepared(sql) { stmt ->
                stmt.bindText(1, kbId)
                terms.forEachIndexed { idx, term ->
                    stmt.bindText(idx + 2, "%" + escapeLike(term) + "%")
                }
                stmt.bindLong(terms.size + 2, (limit * 2).toLong())
                val out = mutableListOf<Pair<String, Float>>()
                while (stmt.step()) {
                    val id = stmt.getText(0)
                    val text = stmt.getText(1)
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
                out.sortedByDescending { it.second }.take(limit)
            }
        }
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
