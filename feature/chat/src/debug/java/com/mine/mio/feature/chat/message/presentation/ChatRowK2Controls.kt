package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.mine.mio.core.model.SurfaceStyleMode

@Composable
internal fun ChatRowK2Controls(state: ChatRowK2State) {
    Row {
        TextButton(onClick = { state.mode = if (state.mode == SurfaceSampleMode.SHARED) SurfaceSampleMode.SPLIT else SurfaceSampleMode.SHARED }) {
            Text(if (state.mode == SurfaceSampleMode.SHARED) "D3 共享" else "D2 分片")
        }
        TextButton(onClick = { state.styleMode = when (state.styleMode) {
            SurfaceStyleMode.Plain -> SurfaceStyleMode.Texture
            SurfaceStyleMode.Texture -> SurfaceStyleMode.Glass
            SurfaceStyleMode.Glass -> SurfaceStyleMode.Plain
        } }) { Text(when (state.styleMode) {
            SurfaceStyleMode.Plain -> "纯色"; SurfaceStyleMode.Texture -> "颗粒"; SurfaceStyleMode.Glass -> "玻璃"
        }) }
        TextButton(onClick = state::resetScene) { Text(if (state.scene == K2Scene.SELECTION) "切工具31" else "切选字") }
    }
    Row {
        TextButton(onClick = state::append) { Text("追加正文") }
        TextButton(onClick = { if (state.away) state.returnToPage() else state.depart() }) { Text(if (state.away) "返回" else "离场") }
        TextButton(onClick = state::requestBottom) { Text("回到底部") }
    }
}
