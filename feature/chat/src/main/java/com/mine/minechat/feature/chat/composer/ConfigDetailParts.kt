package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.chat.R

// 详情页私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val DetailHeaderMinHeight = 56.dp
private val DetailHeaderIconSize = 24.dp
private val DetailHeaderActionPadding = 12.dp

/** 详情页高度上限占弹窗可用高度的比例：**只封顶、不填满**——内容矮就按内容长，超过此值才内滚。 */
internal val configDetailHeightFraction = 0.9f

/**
 * 配置弹窗详情页的公共壳（思考 / 参数共用）：返回头 + 单滚动内容列。
 *
 * **高度 = 内容自适应 + 上限封顶**（2026-10-26 用户令）：外层 `heightIn(max = 可用高 × 0.9)`，
 * 滚动列用 `weight(1f, fill = false)`——内容矮时列按自身高度量（弹窗只长到内容那么高，参数页不再被拉满屏），
 * 内容高时列拿满上限并在内部滚动（思考页模板/档位表长内容照旧）。
 * ⚠ 不能用 `fillMaxHeight(0.9f)`（旧写法）：那是「强制占满 90%」，短内容页下半截全空白。
 *
 * 滚动列消费 `navigationBarsPadding` + `imePadding`（§4 骨架硬约束的弹窗版）：详情页里的多行模板
 * 编辑会拉键盘，视口必须自己压缩，`CursorFollowTextField` 的外层顶起才有物理前提。
 */
@Composable
internal fun ConfigDetailPage(
    title: String,
    onBack: () -> Unit,
    /** 页脚固定槽（多页签详情页挂底部药丸页签条；滚动只滚内容、页脚常驻）。 */
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight * configDetailHeightFraction),
        ) {
            ConfigDetailHeader(title = title, onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Dimens.pageSideInset)
                    .padding(bottom = Dimens.spacingL),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                content = content,
            )
            if (bottomBar != null) {
                // 页脚：药丸页签条 + 手势条避让（与记忆页 bottomBar 同款位置感）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = Dimens.pageSideInset)
                        .padding(bottom = Dimens.segmentTabBottomMargin),
                ) {
                    bottomBar()
                }
            }
        }
    }
}

/** 详情页返回头：左返回箭头 + 标题（无返回箭头 = 用户不知道能滑回去，故恒有）。 */
@Composable
private fun ConfigDetailHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DetailHeaderMinHeight)
            .padding(horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = AppIcons.Back,
                contentDescription = stringResource(R.string.chat_config_detail_back),
                modifier = Modifier.size(DetailHeaderIconSize),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .weight(1f)
                .padding(start = Dimens.spacingXs),
        )
    }
}

/**
 * 详情页分区：小标题（primary titleSmall，右可带动作）+ surfaceBright 圆角卡。
 * 与助手思考子页四分区同构，但本件自持（feature 间禁止互依赖）。
 */
@Composable
internal fun ConfigDetailSection(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Dimens.cardGroupTitleStart),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(
                        horizontal = DetailHeaderActionPadding,
                        vertical = 0.dp,
                    ),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Dimens.cardGroupCorner),
            color = MaterialTheme.colorScheme.surfaceBright,
        ) {
            Column(
                modifier = Modifier.padding(Dimens.spacingM),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                content = content,
            )
        }
    }
}
