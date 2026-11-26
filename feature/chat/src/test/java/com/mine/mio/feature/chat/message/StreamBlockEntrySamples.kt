package com.mine.mio.feature.chat.message

internal data class StreamEntrySample(
    val time: Long, val lines: Int, val characters: Int, val processY: Float?, val tailHeight: Int?,
    val tailBottom: Float?, val inputTop: Float, val overhang: Float?,
    val following: Boolean, val historyAbove: Boolean, val documentVisible: Boolean, val bodyScaleY: Float?,
)

internal data class StreamEntryLayout(
    val time: Long, val tailHeight: Int?, val tailBottom: Float?, val overhang: Float?, val following: Boolean,
)
