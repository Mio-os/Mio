package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 外部消费面的回复归属；请求标识贯穿后台成品回流，不授予任何额外权限。
@Serializable
data class RunOutputOrigin(val consumerId: String, val requestId: String)

// 已生成的真实成品。sourceTool 保留生产工具身份，供消费方配置分流。
@Serializable
data class RunOutputArtifact(
    val kind: String,
    val reference: String,
    val sourceTool: String = "",
)
