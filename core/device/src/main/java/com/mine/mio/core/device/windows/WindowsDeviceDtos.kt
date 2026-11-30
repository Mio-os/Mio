package com.mine.mio.core.device.windows

import com.mine.mio.core.device.DeviceElementHit
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
internal data class ScreenDimsDto(val width: Int, val height: Int)

@Serializable
internal data class ForegroundAppDto(
    val appId: String = "",
    val process: String = "-",
    val title: String = "",
    val pid: Int = 0,
)

@Serializable
internal data class AppEntryDto(val label: String = "", val id: String = "")

@Serializable
internal data class AppInfoDto(
    val found: Boolean = false,
    val name: String = "",
    val pid: Int = 0,
    val title: String = "",
    val path: String = "-",
    val responding: Boolean = true,
)

@Serializable
internal data class ClipboardDto(val text: String = "", val empty: Boolean = true)

@Serializable
internal data class UiaNodeDto(
    val depth: Int = 0,
    val text: String = "",
    val id: String = "",
    val desc: String = "",
    val l: Int = 0,
    val t: Int = 0,
    val r: Int = 0,
    val b: Int = 0,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
) {
    fun toHit(index: Int) = DeviceElementHit(
        index = index,
        text = text,
        desc = desc,
        id = id,
        bounds = intArrayOf(l, t, r, b),
        clickable = clickable,
        editable = editable,
        scrollable = scrollable,
    )
}

internal object WindowsDeviceHelpers {

    fun downscale(src: BufferedImage, maxEdge: Int): BufferedImage {
        val longEdge = maxOf(src.width, src.height)
        val scale = if (longEdge > maxEdge) maxEdge.toDouble() / longEdge else 1.0
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val rgb = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = rgb.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(src, 0, 0, w, h, null)
        } finally {
            g.dispose()
        }
        return rgb
    }

    fun pruneOldShots(dir: File, maxKeep: Int) {
        dir.listFiles { f -> f.isFile && f.name.startsWith("shot_") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(maxKeep)
            ?.forEach { runCatching { it.delete() } }
    }

    fun matchText(value: String, query: String, exact: Boolean): Boolean =
        if (exact) value.equals(query, ignoreCase = true) else value.contains(query, ignoreCase = true)

    fun overlapScore(candidate: String, query: String): Int {
        val c = candidate.lowercase()
        val q = query.lowercase()
        return q.count { it in c }
    }

    fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    fun formatDeviceHits(hits: List<DeviceElementHit>): String = hits.joinToString("\n") { h ->
        buildString {
            append("[").append(h.index).append("] ")
            if (h.text.isNotBlank()) append("text=").append(h.text).append(' ')
            if (h.desc.isNotBlank()) append("desc=").append(h.desc).append(' ')
            if (h.id.isNotBlank()) append("id=").append(h.id).append(' ')
            append("bounds=[").append(h.bounds[0]).append(',').append(h.bounds[1]).append("][")
                .append(h.bounds[2]).append(',').append(h.bounds[3]).append("]")
            append(" center=(").append(h.centerX).append(',').append(h.centerY).append(')')
            val flags = listOfNotNull(
                "click".takeIf { h.clickable },
                "edit".takeIf { h.editable },
                "scroll".takeIf { h.scrollable },
            ).joinToString(",")
            if (flags.isNotEmpty()) append(' ').append(flags)
        }
    }
}
