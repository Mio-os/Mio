package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch

/**
 * 滑动条目卡片的次级动作描述（如预设条目的「取消挂载」动作）。
 */
@Immutable
data class SwipeCardAction(
    val iconKey: MioIconKey,
    val contentDescription: String,
    val onClick: () -> Unit,
)

// 条目卡片：左滑露出「取消 / [可选次级动作] / 删除」操作（删除为危险色）；SwipeToDismissBox 包装，
// content 是任意气泡，左滑背景由本组件提供；供「条目级」列表复用。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeDeleteCard(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryAction: SwipeCardAction? = null,
    deleteContentDescription: String = stringResource(R.string.swipe_delete),
    cancelContentDescription: String = stringResource(R.string.swipe_cancel),
    content: @Composable () -> Unit,
) {
    val swipeState = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val instantReset = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val actionShape = MaterialTheme.mioShapes.pill
    val resetSwipe: () -> Unit = {
        scope.launch {
            if (instantReset) {
                swipeState.snapTo(SwipeToDismissBoxValue.Settled)
            } else {
                swipeState.reset()
            }
        }
    }

    SwipeToDismissBox(
        state = swipeState,
        backgroundContent = {
            val iconPack = LocalMioIconPack.current
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Dimens.spacingS),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MioIconButton(onClick = resetSwipe) {
                    Icon(iconPack.resolve(MioIconKey.Close), contentDescription = cancelContentDescription)
                }
                if (secondaryAction != null) {
                    MioFilledIconButton(
                        onClick = {
                            secondaryAction.onClick()
                            resetSwipe()
                        },
                        active = true,
                        shape = actionShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.styleColors.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
                        ),
                        modifier = Modifier.size(Dimens.entityCardMoreSize),
                    ) {
                        Icon(
                            imageVector = iconPack.resolve(secondaryAction.iconKey),
                            contentDescription = secondaryAction.contentDescription,
                        )
                    }
                }
                MioFilledIconButton(
                    onClick = {
                        onDelete()
                        resetSwipe()
                    },
                    active = true,
                    shape = actionShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.styleColors.colorScheme.error,
                        contentColor = MaterialTheme.styleColors.colorScheme.onError,
                    ),
                    modifier = Modifier.size(Dimens.entityCardMoreSize),
                ) {
                    Icon(iconPack.resolve(MioIconKey.Delete), contentDescription = deleteContentDescription)
                }
            }
        },
        enableDismissFromStartToEnd = false,
        modifier = modifier,
    ) {
        content()
    }
}

@Preview(showBackground = true)
@Composable
private fun SwipeDeleteCardPreview() {
    MioTheme {
        SwipeDeleteCard(
            onDelete = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        ) {
            val cardShape = LocalMioStyleKit.current.tokens.shapes.container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), cardShape),
            ) {
                Text(
                    text = "示例条目",
                    modifier = Modifier.padding(Dimens.spacingL),
                )
            }
        }
    }
}
