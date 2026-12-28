package com.mine.mio.core.model

import kotlinx.serialization.Serializable

enum class TimelineWindowMode { Around, Before, After, Refresh }

@Serializable
data class TimelineWindowRequest(
    val anchorId: String? = null,
    val mode: TimelineWindowMode = TimelineWindowMode.Around,
    val lastId: String? = null,
    val fallbackId: String? = null,
)

@Serializable
data class TimelineWindow(
    val timeline: SessionTimeline,
    val hasOlder: Boolean,
    val newerCount: Int,
    val restoredAnchorId: String?,
)
