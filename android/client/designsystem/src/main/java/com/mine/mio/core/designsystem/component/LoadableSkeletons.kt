package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

/**
 * 与 EntityCard 同形同圆角同间距的微光骨架列表门面（派发至 `StylePack.compositeRenderer.EntityCardSkeletonList`）。
 */
@Composable
fun EntityCardSkeletonList(
    modifier: Modifier = Modifier,
    count: Int = 4,
    grouped: Boolean = false,
    showSubtitle: Boolean = true,
    scrollable: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    LocalMioStyleKit.current.compositeRenderer.EntityCardSkeletonList(
        modifier = modifier,
        count = count,
        grouped = grouped,
        showSubtitle = showSubtitle,
        scrollable = scrollable,
        contentPadding = contentPadding,
    )
}

/**
 * 与 CardGroup 同构的设置/表单分组微光骨架门面（派发至 `StylePack.compositeRenderer.CardGroupSkeleton`）。
 */
@Composable
fun CardGroupSkeleton(
    modifier: Modifier = Modifier,
    groups: Int = 2,
    rowsPerGroup: Int = 3,
) {
    LocalMioStyleKit.current.compositeRenderer.CardGroupSkeleton(
        modifier = modifier,
        groups = groups,
        rowsPerGroup = rowsPerGroup,
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun EntityCardSkeletonListPreview() {
    MioTheme {
        EntityCardSkeletonList(
            count = 3,
            contentPadding = PaddingValues(MaterialTheme.mioBaselines.pageSideInset),
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun CardGroupSkeletonPreview() {
    MioTheme {
        CardGroupSkeleton(
            modifier = Modifier.padding(MaterialTheme.mioBaselines.pageSideInset),
        )
    }
}
