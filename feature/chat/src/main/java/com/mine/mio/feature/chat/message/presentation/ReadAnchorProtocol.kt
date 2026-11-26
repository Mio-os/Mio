package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan

// 消费者身份：主聊天、子任务页与转场旧槽各自独立，不共享可变游标。
data class ConsumerKey(
    val instanceId: String,
    val foregroundEpoch: Long,
)

// 文档级读锚（保留给 SavedScroll / ReadAnchorCodec 序列化兼容）。
data class ReadAnchor(
    val messageId: String,
    val partKey: PartKey,
    val blockSlotId: String,
    val s1Span: SourceSpan,
    val affinity: EndpointAffinity = EndpointAffinity.LEADING,
    val viewportOffsetPx: Int = 0,
    val innerScrollPx: Int = 0,
    val textPosition: Boolean = false,
    val expanded: Boolean? = null,
)
