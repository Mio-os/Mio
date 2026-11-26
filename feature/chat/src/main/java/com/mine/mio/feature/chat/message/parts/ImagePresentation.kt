package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.component.ReportExpansionReady
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter

// Decoding supplies dimensions when repository metadata cannot. This state describes the
// same image for every entry path; it never fixes a manual reveal to a different image slot.
internal class ImagePresentation {
    var decodedAspect by mutableStateOf<Float?>(null)
        private set
    var completed by mutableStateOf(false)
        private set

    fun loaded(painter: Painter) {
        val size = painter.intrinsicSize
        val ratio = size.width / size.height
        if (ratio.isFinite() && ratio > 0f) decodedAspect = ratio
        completed = true
    }

    fun failed() { completed = true }

    @Composable
    fun ReportExpansion(identity: Any, hasDimensions: Boolean, failed: Boolean, geometrySettled: Boolean) {
        ReportExpansionReady(identity, ready = (hasDimensions || completed || failed) && geometrySettled)
    }
}

@Composable
internal fun rememberImagePresentation(identity: Any): ImagePresentation = remember(identity) { ImagePresentation() }
