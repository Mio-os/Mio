package com.mine.minechat.core.network.transport

/**
 * HTTP 非 2xx → 用户可读文案（错误分类映射的**唯一**落点，transport 层）。
 *
 * 口径：toast 只说人话，各状态码给可行动提示；原始响应体细节归抓包调试页
 * （`NetworkDebugInterceptor` 已全量记录），不甩 body 碎片给用户。
 *
 * 归位理由：这条映射原本住在 `ChatStreamRepositoryImpl` 里，属流式能力内部——但任何能力
 * 拿到非 2xx 都该说同一句话。迁到 transport 后各能力只引用，不再各写各的状态码分支。
 */
internal object HttpFailure {

    /** 状态码 → 用户可读文案。未知码回退「请求失败（码）」，保留码便于用户反馈。 */
    fun message(code: Int): String = when (code) {
        400 -> "请求被拒绝（400）：请求参数不符合服务端要求"
        401 -> "认证失败（401）：API 密钥无效或已过期，请检查提供商设置"
        403 -> "无访问权限（403）：密钥被拒绝或无权访问该模型"
        404 -> "接口不存在（404）：请检查基础地址与模型 ID"
        429 -> "触发限流（429）：请求过频或余额不足，请稍后重试"
        in 500..599 -> "服务端错误（$code）：服务暂时不可用，请稍后重试"
        else -> "请求失败（$code）"
    }
}
