package com.mine.minechat.core.database.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.AssistantRefDao
import com.mine.minechat.core.database.dao.McpServerDao
import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.dao.RegexGroupDao
import com.mine.minechat.core.database.dao.RegexScriptDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.dao.ConfigSnapshotDao
import com.mine.minechat.core.database.dao.FlowDao
import com.mine.minechat.core.database.dao.WorldBookDao
import com.mine.minechat.core.database.entity.AssistantEntity
import com.mine.minechat.core.database.entity.AssistantRegexScriptEntity
import com.mine.minechat.core.database.entity.AssistantWorldBookEntity
import com.mine.minechat.core.database.entity.FlowEntity
import com.mine.minechat.core.database.entity.McpServerEntity
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.PresetEntryEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import com.mine.minechat.core.database.entity.RegexGroupEntity
import com.mine.minechat.core.database.entity.RegexScriptEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.database.entity.ConfigSnapshotEntity
import com.mine.minechat.core.database.entity.WorldBookEntity
import com.mine.minechat.core.database.entity.WorldBookEntryEntity

/**
 * MineChat 主数据库（Room）。
 *
 * 基础七表 `assistant / provider / model / session / message / message_part / mcp_server` 表达
 * 「多助手 → 每助手多会话 → 每会话多轮消息树 → 每轮多版本 + 多树叉」，外加 MCP 服务器配置；
 * 详见 `design/claude/architecture.md` §5.1（主库结构与迁移链权威）。
 *
 * ST 组装管线七表（见 `design/功能/ST组装管线/方案.md` §3）：`presets / preset_entries`（预设头+明细）、
 * `world_books / world_book_entries`（世界书头+明细）、`regex_scripts`（正则三来源同表）、
 * `assistant_world_book / assistant_regex_script`（助手↔全局项 多对多引用连接表）；
 * `regex_groups`（全局正则组，成员关系走 regex_scripts.group_id 列，删组仓库层事务级联）。
 *
 * 当前版本 **48**（版本唯一权威 = 下方 `version` 参数；预览期破坏性口径 ⇒ 老库首启清空重建）。
 * v48：`message` 加 `source`（消息来源 kind 小写字面量，`MessageSource`——用户/定时/目标/子代理/
 * 后台作业/外部调用；null = 旔回落 user）。对齐 DSH `MessageSource`：role 管协议语义、source 管
 * 人类视图（用户气泡 vs 触发卡），来源随消息落库不再丢 ⇒ 清库重建。
 * v47：`provider` 加 `provider_kind`（MODEL / VOICE）——提供商与语音渠道显式分家，不再靠
 * 「挂了什么模型」反推；语音 provider 独立 UID、只被语音页匹配 ⇒ 清库重建。
 * v45：`model` 加 `capability_config`（TTS/ASR/未来 IMAGE·VIDEO 的能力参数 JSON）；TTS/ASR 从
 * voice_profiles DataStore 迁入 `provider` + `model`，`provider.api_key` 起 Keystore 加密 ⇒ 清库重建。
 * v44：`model` 加 `thinking_config`（模型级思考配置 JSON；空串 = 跟随所属提供商类型默认）——
 * 思考从“助手/会话三协议配置”下沉为模型资源属性，一个模型只属一个 provider type ⇒ 一份配置即可，
 * 请求侧改读模型；`assistant.thinking` / `session.config.thinking` 随之退役 ⇒ 清库重建。
 * v42：`assistant` 删 18 个配置列（temperature / top_p /
 * thinking_config_* / local_tools / enabled_mcp_tools / knowledge_base_id / workenv_id / image_model_id /
 * compress_* ×4 / prompt_mode / preset_id / world_book_enabled / regex_enabled），改住
 * `config_snapshot(scope = 'ASSISTANT')`；领域 `Assistant` 这 18 字段降为投影 ⇒ 清库重建。
 * v41：新增 `config_snapshot(scope, owner_id, payload, schema_ver, updated_at)`
 * 三层共表（GLOBAL 出厂种子 / ASSISTANT 助手级 / SESSION 会话级）；会话配置从 `session.config` 列
 * **迁入该表**（`scope = 'SESSION'`），`session.config` 列随之退役 ⇒ 清库重建。
 * 领域侧 `ChatSession.config` 保留为**投影**（仓库读会话时从配置表填），调用方零改动。
 * v43：`message_part` 加 `tool_call_id`（服务商原样调用 id）与
 * `signature`（Claude 思考块加密签名）两列——跨任务原样回传 tool_use/tool_result 配对与 thinking
 * 块的前提，缺任一项历史段都拼不出合法请求 ⇒ 清库重建。
 * v40：`assistant` 删 `stream_output` 列——该开关从未接到请求或渲染上
 * （三协议请求体恒写死 `stream: true`、无「非流式解析」路径），属空壳能力，整项拔除 ⇒ 清库重建。
 * v39：`session` 加 `session_type`（MAIN/SUBAGENT）与 `depth`
 * （主 = 0、直接子 = 1）⇒ 清库重建（用户已拍板接受清库；id 同步改完整 UUID v4、去掉 `sub-` 前缀）。
 * v32：`provider` 的「三份地址/路径 6 列」并为单份
 * （`base_url` / `path`）——格式创建即定型、不再切换，三份缓存整台退役。
 * v31：`assistant` 加 `image_model_id` 列（软引用生图模型，方案 D4）。
 * v28：`assistant.thinking_config` 单列 → 三协议三列
 * （`thinking_config_openai` / `_google` / `_claude`，见 [AssistantEntity]）。
 *
 * ★ **预览期破坏性口径**（详版 `design/claude/architecture.md` §5.1 末；根 `CLAUDE.md` §0 三原则第 1 条）：
 * schema 变更 ⇒ **bump 下方 `version` + 清库重建**，**不写迁移**（`DatabaseModule` 已挂
 * `fallbackToDestructiveMigration`）；版本没变而列变了 Room 会直接抛 schema 校验异常，故 **bump 必做**。
 * 迁移链（原 `di/Migrations.kt` / `MigrationsLegacy.kt` / 三个迁移测试）**已整体退役**。
 * **转正式版前必须重建迁移链。**
 */
@Database(
    entities = [
        AssistantEntity::class,
        ProviderEntity::class,
        ModelEntity::class,
        SessionEntity::class,
        ConfigSnapshotEntity::class,
        MessageEntity::class,
        MessagePartEntity::class,
        McpServerEntity::class,
        PresetEntity::class,
        PresetEntryEntity::class,
        WorldBookEntity::class,
        WorldBookEntryEntity::class,
        RegexScriptEntity::class,
        RegexGroupEntity::class,
        AssistantWorldBookEntity::class,
        AssistantRegexScriptEntity::class,
        FlowEntity::class,
    ],
    // v39：session 加 session_type/depth 两列（MAIN/SUBAGENT；主 0、子 1）
    // ⇒ 清库重建（用户事前拍板接受；子代理 id 改完整 UUID v4、去 sub- 前缀）。
    // v33：message 加 last_* 三列（最后一轮请求的真实 prompt/completion/cached）
    // ⇒ 清库重建。
    // v32：provider 六列并为 base_url/path 两列 ⇒ 清库重建
    // （预览期口径：破坏性清库，已事前预告）。
    // v31：assistant 加 image_model_id（软引用生图模型，方案 D4）⇒ 清库重建
    // （预览期口径；破坏性已事前预告——方案 §4，装机后事后回报）。
    // v30：删 `message_variable` 表（MVU 变量框架整体退役，用户明令）⇒ 清库重建。
    // v29：message 加 5 个任务级统计列（stats_*）；token 三列语义升级「末轮快照→本次生成累计」。
    // 语义变更无迁移路径 ⇒ 按铁律清库重建（用户事前拍板接受：历史全清，测试数据）。
    // v34：session 加 parent_session_id 列（null = 正常会话；
    // 非 null = 子代理会话——侧边栏排除、子代理面板按此查询）⇒ 清库重建（用户已批：历史全清）。
    // v35：清掉全部 stats/usage 为 null 的历史回复行——
    // 此后凡落库的生成回复必带两者（provider 不回 usage = 真实 0 值），渲染层无隐藏分支。
    // v38：session 加 config TEXT（创建瞬间定型的助手配置整包 JSON，
    // 助手后改不回溯、生成零引用链）+ **删 prompt_mode 列**（收编为 config.promptMode——#53 的活继承随
    // #47 快照制拍板返工）⇒ 清库重建。
    // v37：assistant 加 prompt_mode（NOT NULL DEFAULT 'SIMPLE'）、
    // session 加 prompt_mode（可空 = 会话级覆盖，null = 继承助手）⇒ 清库重建（预览期口径；
    // 破坏性已事前预告——用户开工令「开始工作」，上下文已预告清库范围与 .mcb 备份途径）。
    // ⚠ destructive：清库重建（预览期口径，历史两连清均获用户批准）。
    // v45（M5）：model 加 capability_config（TTS/ASR/未来 IMAGE·VIDEO 的能力私有参数 JSON）⇒ 清库重建。
    // TTS/ASR 从 voice_profiles DataStore 迁入 provider+model；provider.api_key 起落盘加密。
    // v46（#65 M0）：新增 `flow` 表（流程图资产，payload 整包 JSON 单列存取；runMode/flowId 走
    // config_snapshot payload 加键，无列变更）⇒ 清库重建（预览期口径，装机前已预告备份）。
    // v47：provider 加 provider_kind（MODEL / VOICE）⇒ 清库重建（预览期口径）。
    version = 48,
    // Room 的 exportSchema 缺省为 true ⇒ 必须显式关：无迁移链 = 无 MigrationTestHelper 消费方，
    // 开着只会每 bump 一次多落一个零消费方 JSON。
    exportSchema = false,
)
abstract class MineChatDatabase : RoomDatabase() {
    abstract fun assistantDao(): AssistantDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao
    abstract fun sessionDao(): SessionDao
    abstract fun configSnapshotDao(): ConfigSnapshotDao
    abstract fun flowDao(): FlowDao
    abstract fun messageDao(): MessageDao
    abstract fun messagePartDao(): MessagePartDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun presetDao(): PresetDao
    abstract fun worldBookDao(): WorldBookDao
    abstract fun regexScriptDao(): RegexScriptDao
    abstract fun regexGroupDao(): RegexGroupDao
    abstract fun assistantRefDao(): AssistantRefDao
}