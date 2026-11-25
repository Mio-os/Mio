package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.inlineSpan
import com.mine.mio.feature.chat.message.LocalDocumentReadAnchor
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.parts.respectMessageSurface
import dev.chrisbanes.haze.HazeState

private val DocDetailsMarginV = 4.dp
private val DocDetailsHeaderPad = 10.dp
private val DocDetailsBodyInset = 12.dp
private val DocDetailsIconSize = 16.dp
private val DocDetailsIconGap = 8.dp

// AST 语义 <details> 折叠卡（含展开/收起无障碍语义与读位锚点通知）。
@Composable
internal fun DocumentDetailsView(block: DocumentBlock.Details, hazeState: HazeState?) {
    val source = LocalCanonicalSelectionDocument.current
    val readTarget = LocalDocumentReadAnchor.current
    val targetsBody = source != null && readTarget?.textPosition == true &&
        source.document.id.messageId == readTarget.messageId && source.document.id.partKey == readTarget.partKey &&
        block.children.any { it.s1Span.contains(readTarget.s1Span.start) } &&
        source.inlineSpan(block.summary)?.let { summary ->
            val point = source.document.sourceMap.s1ToS3(readTarget.s1Span, readTarget.affinity).span.start + source.baseOffset
            summary.contains(point)
        } != true
    var expanded by rememberSaveable(block.blockId) { mutableStateOf(block.openByDefault || targetsBody) }
    // A source restore can begin while this saved card is already composed and collapsed.
    LaunchedEffect(readTarget, targetsBody) { if (targetsBody) expanded = true }
    val anchor = LocalListAnchor.current
    val contour = MaterialTheme.shapes.large
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Details, hazeState).respectMessageSurface()
    Surface(
        shape = contour,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = DocDetailsMarginV)
            .surface(style, contour, hazeState),
    ) {
        Column(modifier = Modifier.animateContentSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(contour)
                    .semantics {
                        stateDescription = if (expanded) "已展开" else "已收起"
                        if (expanded) collapse { expanded = false; true } else expand { expanded = true; true }
                    }
                    .clickable {
                        if (!expanded) anchor?.enterReading()
                        expanded = !expanded
                    }
                    .padding(DocDetailsHeaderPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AppIcons.Chevron_Right,
                    contentDescription = null,
                    modifier = Modifier.size(DocDetailsIconSize).rotate(if (expanded) 90f else 0f),
                    tint = MaterialTheme.colorScheme.primary,
                )
                val headerMod = Modifier.weight(1f).padding(start = DocDetailsIconGap)
                if (block.summary.isNotEmpty()) {
                    DocumentInlineText(block.summary, modifier = headerMod)
                } else {
                    Text(
                        text = stringResource(R.string.chat_html_details_default),
                        style = LocalTextStyle.current.copy(fontWeight = FontWeight.Medium),
                        modifier = headerMod,
                    )
                }
            }
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = DocDetailsBodyInset, end = DocDetailsBodyInset, bottom = DocDetailsHeaderPad),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    block.children.forEach { DocumentBlockView(it, hazeState = hazeState) }
                }
            }
        }
    }
}
