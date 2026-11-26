package com.mine.mio.core.contentui.render

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.designsystem.theme.CustomTextFonts

@Composable
fun PlainContentText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val fonts = LocalBodyFonts.current
    StableText(AnnotatedString(text), if (color == Color.Unspecified) style else style.copy(color = color),
        modifier, fonts = fonts, overflow = overflow,
        cacheable = LocalCacheableContent.current && !LocalBodyStreaming.current)
}
