package com.mine.minechat.core.comfyeditor

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.ExtendColors
import com.mine.minechat.core.designsystem.theme.extendColors

internal fun socketColor(type: String, colors: ExtendColors): Color = when (type) {
    "MODEL" -> colors.comfyModel
    "CLIP" -> colors.comfyClip
    "VAE" -> colors.comfyVae
    "CONDITIONING" -> colors.comfyConditioning
    "LATENT" -> colors.comfyLatent
    "IMAGE" -> colors.comfyImage
    "MASK" -> colors.comfyMask
    "VIDEO" -> colors.comfyVideo
    else -> colors.comfyFallback
}

@Composable
internal fun ComfyNodeCard(card: GraphCard, wired: Set<Socket>, state: ComfyEditorState) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Column(Modifier.size(card.width.dp,card.height.dp).clip(shape).background(colors.surfaceContainerHigh)
        .border(1.dp,if (card.id==state.selected) colors.primary else colors.outlineVariant,shape)) {
        Row(Modifier.fillMaxWidth().height(card.headerHeight.dp).background(colors.secondaryContainer)
            .semantics { onClick("编辑节点") { state.selected=card.id; state.inspecting=true; true } }
            .padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(card.title,style=MaterialTheme.typography.titleSmall,color=colors.onSecondaryContainer,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(if (card.title!=card.type) card.type+" · #"+card.id else "#"+card.id,
                    style=MaterialTheme.typography.labelSmall,color=colors.onSecondaryContainer,maxLines=1)
            }
            if (state.doc.output==card.id) Text("最终输出",style=MaterialTheme.typography.labelSmall)
        }
        repeat(maxOf(card.inputs.size,card.outputs.size)) { i ->
            Row(Modifier.fillMaxWidth().height(card.rowHeight.dp),verticalAlignment=Alignment.CenterVertically) {
                card.inputs.getOrNull(i)?.let { SocketLabel(it,it in wired,state) }
                Spacer(Modifier.weight(1f))
                card.outputs.getOrNull(i)?.let { SocketLabel(it,it in wired,state) }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(card.summary.ifBlank { card.type },Modifier.fillMaxWidth().height(card.footerHeight.dp)
            .padding(horizontal=12.dp,vertical=3.dp),style=MaterialTheme.typography.labelMedium,
            color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun SocketLabel(socket: Socket, connected: Boolean, state: ComfyEditorState) {
    val tint = socketColor(socket.type, MaterialTheme.extendColors)
    val armed=state.armed
    val highlight=armed==socket || (armed!=null && (state.compatible(armed,socket) || state.compatible(socket,armed)))
    val dot: @Composable ()->Unit = {
        Box(Modifier.size(12.dp).border(if (highlight) 3.dp else 2.dp,
            if(highlight) MaterialTheme.colorScheme.primary else tint,CircleShape)
            .then(if(connected) Modifier.padding(3.dp).background(tint,CircleShape) else Modifier))
    }
    Row(Modifier.drawBehind {
        if (connected) {
            val edge = if (socket.output) size.width else 0f
            val inner = if (socket.output) edge-PortInset.dp.toPx() else PortInset.dp.toPx()
            drawLine(tint, Offset(edge,center.y), Offset(inner,center.y), 2.4.dp.toPx())
        }
    }.padding(horizontal=(PortInset-6f).dp).semantics(mergeDescendants=true) {
        contentDescription=(if(socket.output) "输出 " else "输入 ")+socket.name+" · "+socket.type
        onClick { state.tap(socket); true }
    },horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
        if (!socket.output) dot()
        Text(socket.name,style=MaterialTheme.typography.labelMedium,fontFamily=FontFamily.Monospace,maxLines=1)
        if (socket.output) dot()
    }
}
