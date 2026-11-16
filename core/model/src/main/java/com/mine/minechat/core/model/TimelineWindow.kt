package com.mine.minechat.core.model

enum class TimelineWindowMode { Around, Before, After, Refresh }

data class TimelineWindowRequest(
    val anchorId: String? = null,
    val mode: TimelineWindowMode = TimelineWindowMode.Around,
    val lastId: String? = null,
    val fallbackId: String? = null,
)

data class TimelineWindow(
    val timeline: SessionTimeline,
    val hasOlder: Boolean,
    val newerCount: Int,
    val restoredAnchorId: String?,
)
