package com.mine.minechat.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.di.MIGRATION_16_17
import com.mine.minechat.core.database.di.MIGRATION_19_20
import com.mine.minechat.core.database.di.MIGRATION_20_21
import com.mine.minechat.core.database.di.MIGRATION_21_22
import com.mine.minechat.core.database.di.MIGRATION_23_24
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 迁移**数据保全**安全网（androidTest 3a，2026-09-26 立项；与 [MigrationChainTest] 互补；
 * 2026-09-29 因行数门把**表重建**两条拆去 [MigrationRebuildDataTest]）。
 *
 * schema 校验抓不住「数据被弄丢/弄错」——本项目绝大多数迁移是 ALTER ADD COLUMN / CREATE TABLE
 * （存量数据不动，schema 校验即足够），逐列断言只给下面三类：
 * - **16→17**：`UPDATE model SET wire_id = id` 回填——全链唯一带 UPDATE 的迁移，
 *   选中态/消息/知识库绑定都指着「wire_id ≡ 老主键」这条等值关系；
 * - **19→20**：ALTER ADD COLUMN 的 **`DEFAULT` 值**——schema 校验**不比较默认值**（见
 *   `MIGRATION_19_20` KDoc），这条是「迁移 DEFAULT ≡ 实体默认」唯一的红点。
 *   ⚠ 本次加的两列（`compress_keep_count` / `compress_threshold`）**已在 22→23 退役**（判定口径改百分比）⇒
 *   本条现在守的是**链上中间态**（v20 快照 + 老库升到 v23 时中途照样要走的 DEFAULT），断言值仍是 ALTER 写的
 *   `15` / `0`，不随实体字段消失而失效。
 * - **20→21**：同形态（`compress_target_tokens` 的 `DEFAULT 1000` ≡ 实体默认 ≡ `core:model` 的
 *   `DEFAULT_COMPRESS_TARGET_TOKENS`），额外钉「ALTER 不动存量压缩列」（`compress_target_tokens` 是 v23 唯一
 *   幸存至今的压缩列，价值比当初更高）。
 * - **21→22**：`model.context_tokens`（模型级上下文窗口）——这条的 `DEFAULT` **被 schema 校验盖住**
 *   （`ModelEntity` 声明了 `@ColumnInfo(defaultValue = "0")`，Room 会真比），所以本条的独有价值是
 *   **数据侧**：存量模型行必须取 `0`（= 未配置）而**不是**任何猜出来的窗口值，且加列后可正常写入。
 * - **23→24**：`assistant.workenv_id`（工作环境软引用）——实体侧不声明 defaultValue（照 knowledge_base_id
 *   先例）⇒ schema 校验不比较默认值，「ALTER 的 `DEFAULT ''` ≡ 实体默认 ≡ 未绑定语义」全链只有这里会红；
 *   顺带钉「ALTER 不动存量绑定列」（knowledge_base_id / compress_trigger_percent 哨兵值原样）。
 *
 * 哨兵行按**当年版本的列定义**手工 INSERT（列清单核自 `schemas/16.json`、`schemas/19.json`、
 * `schemas/20.json`、`schemas/21.json`、`schemas/23.json`），不走 DAO——DAO 是当前版本的形状，喂不进老 schema。
 */
@RunWith(AndroidJUnit4::class)
class MigrationDataTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MineChatDatabase::class.java,
    )

    /** 16→17 wire_id 回填：存量 model 行的 wire_id 必须等于主键 id。 */
    @Test
    fun v16升v17_wire_id按主键回填() {
        helper.createDatabase(TEST_DB, 16).apply {
            execSQL(
                "INSERT INTO model (id, display_name, provider_id, model_type, " +
                    "input_modalities, output_modalities, abilities, enabled) VALUES " +
                    "('gpt-4o', 'GPT-4o', 'p1', 'CHAT', 'text', 'text', '', 1)",
            )
            execSQL(
                "INSERT INTO model (id, display_name, provider_id, model_type, " +
                    "input_modalities, output_modalities, abilities, enabled) VALUES " +
                    "('claude-x', 'Claude X', 'p2', 'CHAT', 'text', 'text', '', 1)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 17, true, MIGRATION_16_17)
        db.query("SELECT id, wire_id FROM model ORDER BY id").use { c ->
            assertEquals(2, c.count)
            while (c.moveToNext()) {
                assertEquals("wire_id 未按主键回填", c.getString(0), c.getString(1))
            }
        }
        db.close()
    }

    /**
     * 19→20 上下文压缩三列：存量助手行的三列必须取 ALTER 的 `DEFAULT`（'' / 15 / 0）。
     *
     * 这条断言比 schema 校验多守一层：**Room 的 schema 校验不比较默认值**（本项目实体不声明
     * `@ColumnInfo(defaultValue=…)` ⇒ 期望侧为 null ⇒ 该项跳过），所以「ALTER 的 DEFAULT 与实体默认值是否
     * 同源」全链只有这里会红。不同值的后果不崩不脏，但老助手（走 ALTER 的 DEFAULT）与新助手（走实体默认）
     * 开箱取值会分叉——改实体默认值时请一并改 `MIGRATION_19_20`。
     *
     * ⚠ 两条断言值（15 / 0）**不随实体字段消失而失效**：两列已在 `MIGRATION_22_23` 退役，从 v19/v20 升上来的
     * 老库仍要逐级跑过这里，DEFAULT 取值照旧要钉（退役后的去向见 `v22升v23_…` 用例）。
     *
     * 哨兵行按 v19 的列定义手工 INSERT（列清单核自 `schemas/19.json`，NOT NULL 无默认值的列一个不能少）。
     */
    @Test
    fun v19升v20_压缩三列存量行取默认值() {
        helper.createDatabase(TEST_DB, 19).apply {
            execSQL(
                "INSERT INTO assistant (id, name, avatar, system_prompt, description, personality, " +
                    "scenario, first_message, mes_examples, nickname, group_only_greetings, " +
                    "alternate_greetings, main_prompt_override, post_history_instructions, creator_notes, " +
                    "creator, character_version, source, card_tags, background, use_gradient_background, " +
                    "background_opacity, stream_output, thinking_config, local_tools, enabled_mcp_tools, " +
                    "knowledge_base_id, world_book_enabled, regex_enabled, sort_order, created_at, updated_at) VALUES " +
                    "('a1', '助手甲', 'av.png', '你是甲', '', '', '', '', '', '', '[]', '[]', '', '', '', '', " +
                    "'', '', '[]', '', 0, 1.0, 1, '', '', '', '', 1, 1, 0, 0, 0)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 20, true, MIGRATION_19_20)
        db.query(
            "SELECT compress_model_id, compress_keep_count, compress_threshold FROM assistant WHERE id = 'a1'"
        ).use { c ->
            assertTrue("迁移后哨兵行丢失", c.moveToFirst())
            assertEquals("压缩模型默认应为未配置", "", c.getString(0))
            assertEquals("保留条数默认值与 MIGRATION_19_20 的 DEFAULT 不同源", 15, c.getInt(1))
            assertEquals("压缩阈值默认值与 MIGRATION_19_20 的 DEFAULT 不同源（0 = 关闭自动）", 0, c.getInt(2))
        }
        db.close()
    }

    /**
     * 20→21 摘要目标 token 列：存量助手行必须取 ALTER 的 `DEFAULT 1000` —— 也就是**升级前的行为**
     * （一期该值是代码常量 `TaskDefinitions.SUMMARY_TARGET_TOKENS = 1000`，2026-09-28 才升为助手级可配）
     * ⇒ 老助手升级后压出来的摘要长度口径不变，没有静默行为漂移。
     *
     * 同 19→20 那条：Room 的 schema 校验**不比较默认值**，所以「ALTER 的 DEFAULT ≡
     * `AssistantEntity.compressTargetTokens` ≡ `core:model` 的 `DEFAULT_COMPRESS_TARGET_TOKENS`」
     * 这条三方一致全链只有这里会红。顺带钉住 ALTER 不动存量压缩列（哨兵行故意给非默认值；
     * 其中保留条数 / 阈值两列在 v23 已退役，但老库升到 v23 的路上仍要经过这里，不被改动这条照旧要验）。
     */
    @Test
    fun v20升v21_摘要目标token存量行取默认值() {
        helper.createDatabase(TEST_DB, 20).apply {
            execSQL(
                "INSERT INTO assistant (id, name, avatar, system_prompt, description, personality, " +
                    "scenario, first_message, mes_examples, nickname, group_only_greetings, " +
                    "alternate_greetings, main_prompt_override, post_history_instructions, creator_notes, " +
                    "creator, character_version, source, card_tags, background, use_gradient_background, " +
                    "background_opacity, stream_output, thinking_config, local_tools, enabled_mcp_tools, " +
                    "knowledge_base_id, compress_model_id, compress_keep_count, compress_threshold, " +
                    "world_book_enabled, regex_enabled, sort_order, created_at, updated_at) VALUES " +
                    "('a1', '助手甲', 'av.png', '你是甲', '', '', '', '', '', '', '[]', '[]', '', '', '', '', " +
                    "'', '', '[]', '', 0, 1.0, 1, '', '', '', '', 'm9', 20, 8000, 1, 1, 0, 0, 0)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 21, true, MIGRATION_20_21)
        db.query(
            "SELECT compress_target_tokens, compress_model_id, compress_keep_count, compress_threshold " +
                "FROM assistant WHERE id = 'a1'"
        ).use { c ->
            assertTrue("迁移后哨兵行丢失", c.moveToFirst())
            assertEquals("目标 token 默认值与 DEFAULT_COMPRESS_TARGET_TOKENS 不同源（= 升级前行为）", 1000, c.getInt(0))
            assertEquals("ALTER 不得改动存量压缩模型列", "m9", c.getString(1))
            assertEquals("ALTER 不得改动存量保留条数列", 20, c.getInt(2))
            assertEquals("ALTER 不得改动存量压缩阈值列", 8000, c.getInt(3))
        }
        db.close()
    }

    /**
     * 21→22 `model.context_tokens`：存量模型行必须取 `DEFAULT 0`（= 未配置）。
     *
     * 「DEFAULT 0 ≡ `ModelEntity` 的 `defaultValue`」这条**由 schema 校验兜住**（实体侧声明了默认值 ⇒
     * Room 会真比较），本条的独有价值在数据侧两条：
     * ① 存量行不许被猜成某个默认窗口（猜 = 将来按错分母压缩，静默算错）；② 加列后该列可正常写入并读回。
     *
     * 哨兵行按 v21 的列定义手工 INSERT（9 列，`wire_id` 已存在；`context_tokens` 尚不存在）。
     */
    @Test
    fun v21升v22_上下文窗口列存量行取零且可写() {
        helper.createDatabase(TEST_DB, 21).apply {
            execSQL(
                "INSERT INTO model (id, wire_id, display_name, provider_id, model_type, " +
                    "input_modalities, output_modalities, abilities, enabled) VALUES " +
                    "('gpt-4o', 'gpt-4o', 'GPT-4o', 'p1', 'CHAT', 'TEXT', 'TEXT', 'TOOL', 1)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 22, true, MIGRATION_21_22)
        db.query("SELECT context_tokens, display_name, abilities, enabled FROM model WHERE id = 'gpt-4o'").use { c ->
            assertTrue("迁移后哨兵行丢失", c.moveToFirst())
            assertEquals("存量行窗口必须为 0（未配置），不得猜默认窗口", 0, c.getInt(0))
            assertEquals("ALTER 不得改动存量模型行", "GPT-4o", c.getString(1))
            assertEquals("ALTER 不得改动存量模型行", "TOOL", c.getString(2))
            assertEquals("ALTER 不得改动存量模型行", 1, c.getInt(3))
        }
        db.execSQL("UPDATE model SET context_tokens = 128000 WHERE id = 'gpt-4o'")
        db.query("SELECT context_tokens FROM model WHERE id = 'gpt-4o'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("加列后应可写入", 128000, c.getInt(0))
        }
        db.close()
    }

    /**
     * 23→24 `assistant.workenv_id`：存量助手行必须取 `DEFAULT ''`（= 未绑定 ⇒ 升级后零行为变化，
     * workenv_* 工具对存量助手一律报「未绑定」而不是绑到猜出来的工作区）。
     *
     * 同 19→20 那条：实体侧不声明 `defaultValue` ⇒ schema 校验**不比较默认值**，「ALTER 的 DEFAULT ≡
     * `AssistantEntity.workenvId` 默认 ≡ `Assistant.workenvId` 默认」这条三方一致全链只有这里会红。
     * 顺带钉住 ALTER 不动存量绑定列（哨兵行故意给 knowledge_base_id / compress_trigger_percent 非默认值）。
     *
     * 哨兵行按 v23 的列定义手工 INSERT（v23 `assistant` 共 40 列，本用例喂满全部 NOT NULL 无默认列——
     * 漏一列即 `SQLITE_CONSTRAINT_NOTNULL`；列清单核自 `schemas/23.json` 的 CREATE，`workenv_id` 尚不存在）。
     */
    @Test
    fun v23升v24_工作环境列存量行取空串且可写() {
        helper.createDatabase(TEST_DB, 23).apply {
            execSQL(
                "INSERT INTO assistant (id, name, avatar, system_prompt, description, personality, " +
                    "scenario, first_message, mes_examples, nickname, group_only_greetings, " +
                    "alternate_greetings, main_prompt_override, post_history_instructions, creator_notes, " +
                    "creator, character_version, source, card_tags, background, use_gradient_background, " +
                    "background_opacity, stream_output, thinking_config, local_tools, enabled_mcp_tools, " +
                    "knowledge_base_id, compress_model_id, compress_target_tokens, compress_trigger_percent, " +
                    "world_book_enabled, regex_enabled, sort_order, created_at, updated_at) VALUES " +
                    "('a1', '助手甲', 'av.png', '你是甲', '', '', '', '', '', '', '[]', '[]', '', '', '', " +
                    "'', '', '', '[]', '', 0, 1.0, 1, '', '', '', 'kb1', '', 1000, 75, 1, 1, 0, 0, 0)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 24, true, MIGRATION_23_24)
        db.query(
            "SELECT workenv_id, knowledge_base_id, compress_trigger_percent FROM assistant WHERE id = 'a1'"
        ).use { c ->
            assertTrue("迁移后哨兵行丢失", c.moveToFirst())
            assertEquals("存量行必须取空串（未绑定），不得猜绑定", "", c.getString(0))
            assertEquals("ALTER 不得改动存量知识库绑定列", "kb1", c.getString(1))
            assertEquals("ALTER 不得改动存量压缩触发比例列", 75, c.getInt(2))
        }
        db.execSQL("UPDATE assistant SET workenv_id = 'w1' WHERE id = 'a1'")
        db.query("SELECT workenv_id FROM assistant WHERE id = 'a1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("加列后应可写入", "w1", c.getString(0))
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-data-test"
    }
}
