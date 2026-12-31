package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

/**
 * 滑动条目卡片的次级动作描述（如预设条目的「取消挂载」动作）。
 */
@Immutable
data class SwipeCardAction(
    val iconKey: MioIconKey,
    val contentDescription: String,
    val onClick: () -> Unit,
)

// 条目左滑删除卡片唯一 A 类门面（派发至 StylePack.compositeRenderer.SwipeDeleteCard）。
@Composable
fun SwipeDeleteCard(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryAction: SwipeCardAction? = null,
    deleteContentDescription: String = stringResource(R.string.swipe_delete),
    cancelContentDescription: String = stringResource(R.string.swipe_cancel),
    content: @Composable () -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.SwipeDeleteCard(
        onDelete = onDelete,
        modifier = modifier,
        secondaryAction = secondaryAction,
        deleteContentDescription = deleteContentDescription,
        cancelContentDescription = cancelContentDescription,
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun SwipeDeleteCardPreview() {
    MioTheme {
        SwipeDeleteCard(
            onDelete = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(MaterialTheme.mioSpacing.l),
        ) {
            val cardShape = LocalMioStyleKit.current.tokens.shapes.container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), cardShape),
            ) {
                Text(
                    text = "示例条目",
                    modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
                )
            }
        }
    }
}
