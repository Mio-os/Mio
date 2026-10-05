package com.mine.minechat.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.database.di.MIGRATION_4_5
import com.mine.minechat.core.database.di.MIGRATION_5_6
import com.mine.minechat.core.database.di.MIGRATION_6_7
import com.mine.minechat.core.database.di.MIGRATIONS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room 迁移链安全网（androidTest 3a，2026-09-26 立项；真机 instrumented）。
 *
 * 守「禁 destructive 重建」铁律（CLAUDE.md §3）：
 * 1. 每个已声明 Migration 应用后的 schema 必须与导出的 `schemas/<版本>.json` **逐字节一致**
 *    （`runMigrationsAndValidate`）；
 * 2. 全路径组合腿（4→7、8→当前版本）同样落进目标 schema——单级过不等于连跑过（真实升级是连跑）；
 * 3. 声明链自 v4 起必须连续到当前版本、唯一豁免缺口 = **7→8**（性能账 §11.3 #12 裁定免修：
 *    v7 从未分发 ⇒ 不可达）——将来谁 bump version 忘写迁移，本测试当场红并点名缺哪一级，
 *    比等真机开库抛异常直观。
 *
 * ⚠ 1→2/2→3/3→4 未声明（早期迭代版本，从未分发，`schemas/3.json` 亦缺失），与 #12 同属
 * 「不可达」口径 ⇒ 链起点是 **v4** 而非 v1，勿把「从 1 测起」当遗漏。
 */
@RunWith(AndroidJUnit4::class)
class MigrationChainTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MineChatDatabase::class.java,
    )

    /** 全部已声明迁移逐个过 schema 校验（4→5 … 当前版本，除豁免缺口 7→8；新增迁移自动纳入）。 */
    @Test
    fun 每个已声明迁移单独过schema校验() {
        MIGRATIONS.forEach { m ->
            helper.createDatabase(TEST_DB, m.startVersion).close()
            helper.runMigrationsAndValidate(TEST_DB, m.endVersion, true, m).close()
        }
    }

    /** 全路径两条组合腿：4→7 与 8→当前版本（老装机跨过豁免缺口的真实升级路线，后半程连跨多级）。 */
    @Test
    fun 全路径组合腿落进目标schema() {
        helper.createDatabase(TEST_DB, 4).close()
        helper.runMigrationsAndValidate(TEST_DB, 7, true, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7).close()

        helper.createDatabase(TEST_DB, 8).close()
        val afterGap = MIGRATIONS.filter { it.startVersion >= 8 }.toTypedArray()
        helper.runMigrationsAndValidate(TEST_DB, CURRENT_VERSION, true, *afterGap).close()
    }

    /**
     * 防回归闸：声明链自 v4 连续到当前版本（唯一豁免缺口 7→8）、全部为相邻增量（本项目迁移规矩）、
     * 且无迁移超出当前版本（防降版残留）。
     */
    @Test
    fun 迁移链除豁免缺口外无断档() {
        val declared = MIGRATIONS.map { it.startVersion to it.endVersion }.toSet()
        declared.forEach { (s, e) ->
            assertEquals("Migration($s,$e) 违反「相邻增量」迁移规矩", s + 1, e)
        }
        val missing = (4 until CURRENT_VERSION).filter { v -> v != 7 && (v to v + 1) !in declared }
        assertTrue(
            "迁移链断档 $missing：bump version 必须补 Migration；若属新豁免缺口需用户裁定并更新本测试",
            missing.isEmpty(),
        )
        assertTrue("声明的迁移超出当前版本 $CURRENT_VERSION", declared.all { it.second <= CURRENT_VERSION })
    }

    private companion object {
        const val TEST_DB = "migration-chain-test"
        const val SCHEMA_ASSET_DIR = "com.mine.minechat.core.database.db.MineChatDatabase"

        /**
         * 当前版本从**挂进 assets 的 schema 导出**现读（取最大版本号）——bump version 时本文件零改动。
         *
         * ⚠ 不能改读 `@Database` 注解（真机实测 NPE，2026-09-26）：Room 的 `@Database` 是
         * **CLASS retention**，运行时 `getAnnotation` 恒 null；从 assets 现读还顺带验证了
         * build.gradle.kts 的 androidTest assets 挂载真实生效（挂载失效 ⇒ 这里直接 error 点名）。
         */
        val CURRENT_VERSION: Int = InstrumentationRegistry.getInstrumentation()
            .context.assets.list(SCHEMA_ASSET_DIR)
            ?.mapNotNull { it.substringBefore(".json").toIntOrNull() }
            ?.maxOrNull()
            ?: error("assets/$SCHEMA_ASSET_DIR 下没有任何 schema 导出——androidTest assets 挂载失效？")
    }
}
