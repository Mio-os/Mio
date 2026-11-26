package com.mine.mio.core.contentui.render

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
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
    val styled = if (fonts === CustomTextFonts.System) null else fonts.rememberText(text)
    val selection = if (styled == null) inlineSelectionText(text) else inlineSelectionText(styled)
    val annotated = selection?.text ?: styled
    if (annotated == null) {
        Text(text, modifier, color = color, style = style, overflow = overflow)
    } else {
        Text(
            annotated,
            modifier.then(selection?.modifier ?: Modifier),
            color = color,
            style = style,
            overflow = overflow,
            onTextLayout = selection?.onTextLayout ?: {},
        )
    }
}
