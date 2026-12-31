package com.mine.mio.feature.regex.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.regex.R
import com.mine.mio.core.designsystem.component.MioChip
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

private val PlacementOrder = listOf(
    RegexPlacement.USER_INPUT,
    RegexPlacement.AI_OUTPUT,
    RegexPlacement.REASONING,
)

internal fun placementLabelRes(placement: RegexPlacement): Int = when (placement) {
    RegexPlacement.USER_INPUT -> R.string.regex_placement_user_input
    RegexPlacement.AI_OUTPUT -> R.string.regex_placement_ai_output
    RegexPlacement.REASONING -> R.string.regex_placement_reasoning
}

@Composable
internal fun regexSummary(script: RegexScript): String {
    val state = stringResource(
        if (script.disabled) R.string.regex_state_disabled else R.string.regex_state_enabled,
    )
    val placements = if (script.placement.isEmpty()) {
        stringResource(R.string.regex_summary_no_placement)
    } else {
        val labels = ArrayList<String>(script.placement.size)
        for (placement in script.placement) {
            labels += stringResource(placementLabelRes(placement))
        }
        labels.joinToString("/")
    }
    return "$state · $placements"
}

@Composable
internal fun PlacementChipGrid(
    selected: Set<RegexPlacement>,
    onToggle: (RegexPlacement) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        PlacementOrder.chunked(2).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                rowItems.forEach { placement ->
                    MioChip(
                        selected = placement in selected,
                        onClick = { onToggle(placement) },
                        label = { Text(stringResource(placementLabelRes(placement))) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PlacementChipGridPreview() {
    MioTheme {
        PlacementChipGrid(
            selected = setOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
            onToggle = {},
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
        )
    }
}
