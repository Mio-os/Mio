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
    );

    companion object {
        private val byKey: Map<String, PluginPermission> = entries.associateBy { it.key }
        val KNOWN_KEYS: Set<String> = byKey.keys

        fun fromKey(key: String): PluginPermission? = byKey[key]

        fun resolveAll(keys: Collection<String>): List<PluginPermission> =
            keys.mapNotNull { byKey[it] }.distinct()
    }
}
