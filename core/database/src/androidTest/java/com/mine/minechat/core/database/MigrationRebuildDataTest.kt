package com.mine.minechat.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.di.MIGRATION_22_23
import com.mine.minechat.core.database.di.MIGRATION_9_10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 迁移数据保全安全网 · **表重建**分册（2026-09-29 自 [MigrationDataTest] 拆出，行数门）。
 *
 * 全链只有两条迁移是 `rename → create → copy → drop` 的表重建（9→10、22→23），也正是**唯一能静默丢数据 /
 * 清库**的两条 ⇒ 单独成册做逐列断言 + 级联安全网。其余形态（ALTER 的 DEFAULT 值、UPDATE 回填）留在
 * [MigrationDataTest]，schema 快照校验见 [MigrationChainTest]。
 *
 * ⚠ 22→23 的**安全前提**：migration 期间外键尚未开启（生成的 `MineChatDatabase_Impl.onOpen` 才
 * `PRAGMA foreign_keys = ON`，而它在 migrations 之后跑）⇒ `DROP TABLE assistant` 不会级联删 `session`
 * （`session.assistant_id` 是 `onDelete = CASCADE`）。本册的哨兵 session / message 断言就是那条前提的红点；
 * 将来谁往迁移链前面插一句 `PRAGMA foreign_keys = ON`，这里必须炸。
 *
 * 哨兵行按**当年版本的列定义**手工 INSERT（列清单核自 `schemas/9.json`、`schemas/22.json`），
 * 不走 DAO——DAO 是当前版本的形状，喂不进老 schema。
 */
@RunWith(AndroidJUnit4::class)
class MigrationRebuildDataTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MineChatDatabase::class.java,
    )

    /** 9→10 assistant 重建：16 列值逐列幸存（含 REAL 精度与可空 model_id）。 */
    @Test
    fun v9升v10_assistant重建16列逐列幸存() {
        helper.createDatabase(TEST_DB, 9).apply {
            execSQL(
                "INSERT INTO assistant (id, name, avatar, system_prompt, model_id, background, " +
                    "use_gradient_background, background_opacity, stream_output, temperature, top_p, " +
                    "local_tools, enabled_mcp_tools, sort_order, created_at, updated_at) VALUES " +
                    "('a1', '助手甲', 'av.png', '你是甲', 'm1', 'bg.png', 1, 0.75, 1, 0.77, 0.88, " +
                    "'web_search', 'srv1', 3, 111, 222)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, MIGRATION_9_10)
        db.query("SELECT * FROM assistant WHERE id = 'a1'").use { c ->
            assertTrue("重建后哨兵行丢失", c.moveToFirst())
            fun s(col: String) = c.getString(c.getColumnIndexOrThrow(col))
            fun i(col: String) = c.getInt(c.getColumnIndexOrThrow(col))
            fun d(col: String) = c.getDouble(c.getColumnIndexOrThrow(col))
            fun l(col: String) = c.getLong(c.getColumnIndexOrThrow(col))
            assertEquals("重建后列数不对（拷贝清单漂移？）", 16, c.columnCount)
            assertEquals("助手甲", s("name"))
            assertEquals("av.png", s("avatar"))
            assertEquals("你是甲", s("system_prompt"))
            assertEquals("m1", s("model_id"))
            assertEquals("bg.png", s("background"))
            assertEquals(1, i("use_gradient_background"))
            assertEquals(0.75, d("background_opacity"), EPS)
            assertEquals(1, i("stream_output"))
            assertEquals(0.77, d("temperature"), EPS)
            assertEquals(0.88, d("top_p"), EPS)
            assertEquals("web_search", s("local_tools"))
            assertEquals("srv1", s("enabled_mcp_tools"))
            assertEquals(3, i("sort_order"))
            assertEquals(111L, l("created_at"))
            assertEquals(222L, l("updated_at"))
        }
        db.close()
    }

    /**
     * 22→23 assistant 重建 + 旧两列退役（自动压缩判定口径重写的落点）。四条一起钉：
     *
     * ① **重建不丢列/不丢值**：38 个共有列里挑几个带特征的值（可空 `model_id` / `preset_id`、REAL
     *    `temperature`、NULL `top_p`）逐列断言；`compress_target_tokens` 是 v23 唯一幸存至今的压缩列，
     *    给非默认值 1234 以证明重建的 INSERT 清单没漏它（漏了 = 静默把用户的摘要目标打回 1000）。
     * ② **旧两列真退役**：`PRAGMA table_info(assistant)` 里不许再出现
     *    `compress_keep_count` / `compress_threshold`（SQLite 不能 DROP COLUMN ⇒ 只能靠重建，
     *    这条断言就是「重建清单确实没把它们抄回来」的红点）。
     * ③ **两个新列取 0 / 30**：旧阈值无从换算成百分比 ⇒ 一律写「关闭自动 / 保留 30%」，不猜也不做
     *    「保留过去开关意图」的分支（见 `MIGRATION_22_23` KDoc）。
     * ④ **哨兵 session / message 行必须还在**：`DROP TABLE assistant` 若级联，`session`（`assistant_id`
     *    CASCADE）连同全部消息一起没 ⇒ 这是本迁移唯一能静默清库的路径，见类 KDoc 的前提。
     *
     * 哨兵 assistant 行按 v22 的列定义手工 INSERT（列清单核自 `schemas/22.json`，NOT NULL 无默认值的列一个不能少）。
     */
    @Test
    fun v22升v23_压缩两列退役且会话消息不被级联删() {
        helper.createDatabase(TEST_DB, 22).apply {
            execSQL(
                "INSERT INTO assistant (id, name, avatar, system_prompt, model_id, description, personality, " +
                    "scenario, first_message, mes_examples, nickname, group_only_greetings, alternate_greetings, " +
                    "main_prompt_override, post_history_instructions, creator_notes, creator, character_version, " +
                    "source, card_tags, background, use_gradient_background, background_opacity, stream_output, " +
                    "temperature, thinking_config, local_tools, enabled_mcp_tools, knowledge_base_id, " +
                    "compress_model_id, compress_keep_count, compress_threshold, compress_target_tokens, " +
                    "preset_id, world_book_enabled, regex_enabled, sort_order, created_at, updated_at) VALUES " +
                    "('a1', '助手甲', 'av.png', '你是甲', 'm1', '', '', '', '', '', '', '[]', '[]', '', '', '', '', " +
                    "'', '', '[]', '', 1, 0.75, 1, 0.77, '', '', '', '', 'm9', 20, 8000, 1234, 'p1', 1, 1, 3, 111, 222)",
            )
            execSQL(
                "INSERT INTO session (id, assistant_id, title, model_id, created_at, updated_at, pinned) " +
                    "VALUES ('s1', 'a1', '会话甲', 'm1', 111, 222, 1)",
            )
            execSQL(
                "INSERT INTO message (id, session_id, role, version_index, is_selected, content, created_at) " +
                    "VALUES ('msg1', 's1', 'USER', 0, 1, '你好', 111)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 23, true, MIGRATION_22_23)

        // ② 旧两列退役（重建清单没把它们抄回来）
        val columns = mutableListOf<String>()
        db.query("PRAGMA table_info(assistant)").use { c ->
            val nameIdx = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) columns += c.getString(nameIdx)
        }
        assertEquals("重建后列数不对（拷贝清单漂移？）", 40, columns.size)
        assertTrue("compress_keep_count 应已退役", "compress_keep_count" !in columns)
        assertTrue("compress_threshold 应已退役", "compress_threshold" !in columns)

        // ① + ③ 存量行逐列幸存；两个新列取 DEFAULT
        db.query("SELECT * FROM assistant WHERE id = 'a1'").use { c ->
            assertTrue("重建后哨兵行丢失", c.moveToFirst())
            fun s(col: String) = c.getString(c.getColumnIndexOrThrow(col))
            fun i(col: String) = c.getInt(c.getColumnIndexOrThrow(col))
            fun d(col: String) = c.getDouble(c.getColumnIndexOrThrow(col))
            fun l(col: String) = c.getLong(c.getColumnIndexOrThrow(col))
            assertEquals("助手甲", s("name"))
            assertEquals("可空列 model_id 未幸存", "m1", s("model_id"))
            assertEquals("可空列 preset_id 未幸存", "p1", s("preset_id"))
            assertEquals(0.75, d("background_opacity"), EPS)
            assertEquals(0.77, d("temperature"), EPS)
            assertTrue("可空列 top_p 应为 NULL（不是被填成 0）", c.isNull(c.getColumnIndexOrThrow("top_p")))
            assertEquals("compress_model_id 未幸存", "m9", s("compress_model_id"))
            assertEquals("compress_target_tokens 未幸存（摘要目标被打回默认？）", 1234, i("compress_target_tokens"))
            assertEquals(3, i("sort_order"))
            assertEquals(111L, l("created_at"))
            assertEquals(222L, l("updated_at"))
            assertEquals("触发比例应取 0（旧阈值无从换算成百分比，不得猜）", 0, i("compress_trigger_percent"))
            assertEquals("保留比例应取 DEFAULT 30", 30, i("compress_keep_percent"))
        }

        // ④ DROP TABLE assistant 不得级联（外键在 migration 期间未开启）
        db.query("SELECT COUNT(*) FROM session WHERE id = 's1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("session 被级联删了——本迁移的前提（外键未开启）被破坏", 1, c.getInt(0))
        }
        db.query("SELECT content FROM message WHERE id = 'msg1'").use { c ->
            assertTrue("message 被级联删了——本迁移的前提（外键未开启）被破坏", c.moveToFirst())
            assertEquals("你好", c.getString(0))
        }

        // 加列后可正常写入（用户随后在 UI 上拨出的比例要能落库）
        db.execSQL("UPDATE assistant SET compress_trigger_percent = 75, compress_keep_percent = 35 WHERE id = 'a1'")
        db.query("SELECT compress_trigger_percent, compress_keep_percent FROM assistant WHERE id = 'a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(75, c.getInt(0))
            assertEquals(35, c.getInt(1))
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-rebuild-test"
        const val EPS = 1e-9
    }
}