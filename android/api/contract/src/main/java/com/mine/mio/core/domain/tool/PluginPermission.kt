package com.mine.mio.core.domain.tool

// 插件权限风险分级：
// - STANDARD：基础白名单（常规展示，不弹风险警告）
// - PRIVACY：隐私数据读取（安装弹窗醒目提醒）
// - HIGH_RISK：高危写入与控制（安装弹窗红色强警告）
enum class PluginPermissionTier {
    STANDARD,
    PRIVACY,
    HIGH_RISK,
}

// 插件声明权限单一权威表：
// 安装校验（fail-closed）与运行时 mio.* 桥挂载严格共用本枚举，未声明权限一律不可见。
enum class PluginPermission(
    val key: String,
    val tier: PluginPermissionTier,
    val title: String,
    val description: String,
) {
    HTTP(
        key = "http",
        tier = PluginPermissionTier.STANDARD,
        title = "网络请求",
        description = "发起外部 HTTP/HTTPS 网络请求",
    ),
    WEBSOCKET(
        key = "ws",
        tier = PluginPermissionTier.STANDARD,
        title = "WebSocket 长连接",
        description = "建立并维持外部 WebSocket/WSS 长连接以实时收发消息",
    ),
    RUNTIME(
        key = "runtime",
        tier = PluginPermissionTier.STANDARD,
        title = "后台运行",
        description = "在后台持续轮询并接收宿主事件",
    ),
    AGENT_SEND(
        key = "agent.send",
        tier = PluginPermissionTier.STANDARD,
        title = "发送消息与触发回复",
        description = "向指定会话发送消息、触发 AI 回复或停止生成",
    ),
    SESSIONS_READ(
        key = "sessions.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取会话",
        description = "读取会话列表与会话基本信息",
    ),
    MESSAGES_READ(
        key = "messages.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取聊天记录",
        description = "读取历史消息及所有会话的回复正文",
    ),
    ASSISTANTS_READ(
        key = "assistants.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取助手配置",
        description = "读取助手列表、提示词与默认配置",
    ),
    MODELS_READ(
        key = "models.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取模型列表",
        description = "读取已配置模型摘要（不含 API 密钥）",
    ),
    MEMORY_READ(
        key = "memory.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取记忆",
        description = "读取会话、助手与全局记忆文件",
    ),
    KNOWLEDGE_READ(
        key = "knowledge.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "检索知识库",
        description = "查看知识库列表并执行语义检索",
    ),
    PRESETS_READ(
        key = "presets.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取提示词资产",
        description = "读取预设与显示正则脚本",
    ),
    MEDIA_READ(
        key = "media.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取图片与视频",
        description = "读取 Mio 图片与视频作品、媒体信息、可复用公网链接与原件内容",
    ),
    VOICE(
        key = "voice",
        tier = PluginPermissionTier.PRIVACY,
        title = "语音识别与合成",
        description = "调用已配置的云端语音合成（TTS）与语音转文字（ASR）服务",
    ),
    WORKSPACE_READ(
        key = "workspace.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取工作区文件",
        description = "查看工作区列表、浏览目录与读取工作区文本文件",
    ),
    AUTOMATION_READ(
        key = "automation.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取自动化任务",
        description = "查看已配置的定时与轮次自动化任务",
    ),
    SKILLS_READ(
        key = "skills.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取技能资产",
        description = "查看全局及随包技能列表与技能正文文件",
    ),
    SETTINGS_READ(
        key = "settings.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取用户配置与选中态",
        description = "读取用户档案、主题外观、全局配置种子与当前选中项",
    ),
    STATS_READ(
        key = "stats.read",
        tier = PluginPermissionTier.PRIVACY,
        title = "读取用量与作业统计",
        description = "读取 Token 用量、存储空间统计与后台作业列表",
    ),
    SESSIONS_WRITE(
        key = "sessions.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "管理会话数据",
        description = "创建、修改或删除会话",
    ),
    MESSAGES_WRITE(
        key = "messages.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改聊天记录",
        description = "向会话直接写入或删除消息",
    ),
    ASSISTANTS_WRITE(
        key = "assistants.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改助手配置",
        description = "创建、修改或删除助手",
    ),
    TOOLS_INVOKE(
        key = "tools.invoke",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "调用内置与 MCP 工具",
        description = "列出并直接执行 Mio 本地工具与 MCP 工具",
    ),
    MEMORY_WRITE(
        key = "memory.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改记忆文件",
        description = "写入、覆盖或删除记忆文件",
    ),
    KNOWLEDGE_WRITE(
        key = "knowledge.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "管理知识库与文档",
        description = "新建或删除知识库，以及导入或删除知识库文档",
    ),
    PRESETS_WRITE(
        key = "presets.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改提示词资产",
        description = "创建、修改或删除预设与显示正则脚本",
    ),
    MEDIA_WRITE(
        key = "media.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "写入媒体与读取视频",
        description = "向 Mio 图库导入或删除图片，以及读取并导出本地视频作品",
    ),
    WORKSPACE_WRITE(
        key = "workspace.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改工作区文件",
        description = "创建工作区以及新增、覆写或删除工作区文件",
    ),
    AUTOMATION_WRITE(
        key = "automation.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "控制自动化任务",
        description = "创建、修改、删除或手动触发自动化任务",
    ),
    SKILLS_WRITE(
        key = "skills.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改技能资产",
        description = "创建、编辑或删除全局技能目录与文件",
    ),
    SESSIONS_FORK(
        key = "sessions.fork",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "分叉会话历史",
        description = "完整拷贝现有会话及消息树以创建独立分支会话",
    ),
    SETTINGS_WRITE(
        key = "settings.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改用户配置与选中态",
        description = "修改用户资料、全局默认配置或切换当前选中模型/助手/会话",
    ),
    PROVIDERS_READ(
        key = "providers.read",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "读取模型服务商与 API Key",
        description = "读取全部模型服务商连接地址与明文 API Key 凭据",
    ),
    PROVIDERS_WRITE(
        key = "providers.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改服务商与模型配置",
        description = "新增、修改或删除模型服务商及其挂载模型",
    ),
    MCP_READ(
        key = "mcp.read",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "读取 MCP 配置与鉴权头",
        description = "读取全部 MCP 服务器地址、自定义请求头与连接配置",
    ),
    MCP_WRITE(
        key = "mcp.write",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "修改 MCP 服务器配置",
        description = "新增、修改或删除 MCP 服务器连接配置",
    ),
    BACKUP_MANAGE(
        key = "backup.manage",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "管理整机数据备份",
        description = "估算应用数据体量并触发整机数据备份导出",
    ),
    STORAGE_CLEAN(
        key = "storage.clean",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "扫描与清理孤儿存储",
        description = "扫描并清理已失效会话日志、附件及孤儿残留数据",
    ),
    DEBUG_READ(
        key = "debug.read",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "读取网络抓包与调试日志",
        description = "读取应用内 HTTP 抓包记录与最近系统日志",
    ),
    DEVICE_CONTROL(
        key = "device.control",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "读取系统权限与设备状态",
        description = "查询系统权限授予状态、Device use 通道状态及读写桌宠设置",
    ),
    AGENT_HOOKS(
        key = "agent.hooks",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "挂载 Agent 运行时钩子",
        description = "介入轮次前后、工具拦截改参、同轮续跑、会话压缩与子代理执行",
    ),
    LLM_COMPLETE(
        key = "llm.complete",
        tier = PluginPermissionTier.PRIVACY,
        title = "调用模型补全",
        description = "在插件与钩子内发起无会话单次模型补全请求（走统一模型配置，不暴露 API Key）",
    ),
    AGENT_RUN_TASK(
        key = "agent.run_task",
        tier = PluginPermissionTier.HIGH_RISK,
        title = "执行隔离 Agent 子任务",
        description = "在插件与钩子内启动受步数与权限边界约束的隔离 AgentLoop 子任务并等待结果",
    );

    companion object {
        private val byKey: Map<String, PluginPermission> = entries.associateBy { it.key }
        val KNOWN_KEYS: Set<String> = byKey.keys

        // 对齐 Rust `mio-plugin/src/manifest.rs` 通用宿主别名表，禁止 UI 层各自硬编码别名集合。
        val TIER3_HOST_ALIASES: Set<String> = setOf(
            "shell",
            "exec",
            "fs.write",
            "fs.host",
            "fs.all",
            "system",
            "browser",
            "env",
            "process",
        )
        val TIER2_HOST_ALIASES: Set<String> = setOf(
            "network",
            "websocket",
            "clipboard",
            "chat.read",
            "notifications",
            "fs.read",
        )

        fun fromKey(key: String): PluginPermission? {
            val clean = key.trim()
            byKey[clean]?.let { return it }
            val base = clean.substringBefore(':')
            return if (base != clean) byKey[base] else null
        }

        fun matchesAlias(rawKey: String, aliases: Set<String>): Boolean {
            val norm = rawKey.trim().lowercase()
            return norm in aliases || aliases.any { norm.startsWith("$it:") }
        }

        fun isHighRiskHostAlias(rawKey: String): Boolean =
            fromKey(rawKey.trim().lowercase()) == null && matchesAlias(rawKey, TIER3_HOST_ALIASES)

        fun isPrivacyHostAlias(rawKey: String): Boolean =
            fromKey(rawKey.trim().lowercase()) == null && matchesAlias(rawKey, TIER2_HOST_ALIASES)

        fun classifyKeyTier(rawKey: String): PluginPermissionTier {
            val norm = rawKey.trim().lowercase()
            fromKey(norm)?.let { return it.tier }
            return when {
                matchesAlias(norm, TIER3_HOST_ALIASES) -> PluginPermissionTier.HIGH_RISK
                matchesAlias(norm, TIER2_HOST_ALIASES) -> PluginPermissionTier.PRIVACY
                else -> PluginPermissionTier.STANDARD
            }
        }

        fun resolveAll(keys: Collection<String>): List<PluginPermission> =
            keys.mapNotNull { fromKey(it) }.distinct()

        /** 将含细粒度域名白名单的权限键（如 `http:api.telegram.org`）格式化为可读展示名。 */
        fun displayLabel(rawKey: String): String {
            val clean = rawKey.trim()
            val perm = fromKey(clean) ?: return clean
            val scope = clean.substringAfter(':', "")
            return if (scope.isNotBlank()) "${perm.title} ($scope)" else perm.title
        }
    }
}
