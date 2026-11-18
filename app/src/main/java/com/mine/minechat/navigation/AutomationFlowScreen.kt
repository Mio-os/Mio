package com.mine.minechat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.feature.automation.AutomationList
import com.mine.minechat.feature.automation.R as AutomationR
import com.mine.minechat.feature.flow.FlowList
import com.mine.minechat.feature.flow.FlowListViewModel
import com.mine.minechat.feature.flow.R as FlowR
import com.mine.minechat.feature.settings.R as SettingsR
import org.koin.androidx.compose.koinViewModel

internal enum class AutomationFlowTab(val labelRes: Int, val createRes: Int) {
    Automation(AutomationR.string.automation_title, AutomationR.string.automation_create),
    Flow(FlowR.string.flow_title, FlowR.string.flow_create_title),
}

@Composable
internal fun AutomationFlowScreen(
    initialTab: AutomationFlowTab,
    onBack: () -> Unit,
    onOpenTask: (AutomationTask) -> Unit,
    onCreateTask: () -> Unit,
    onOpenFlow: (FlowGraph) -> Unit,
    flowViewModel: FlowListViewModel = koinViewModel(),
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    AutomationFlowContent(
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = onBack,
        onCreate = when (AutomationFlowTab.entries[selectedTab]) {
            AutomationFlowTab.Automation -> onCreateTask
            AutomationFlowTab.Flow -> flowViewModel::onCreateClick
        },
    ) { tab ->
        when (tab) {
            AutomationFlowTab.Automation -> AutomationList(onOpenTask = onOpenTask)
            AutomationFlowTab.Flow -> FlowList(viewModel = flowViewModel, onFlowClick = onOpenFlow)
        }
    }
}

@Composable
private fun AutomationFlowContent(
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    content: @Composable (AutomationFlowTab) -> Unit,
) {
    SettingsTabsPage(
        title = stringResource(SettingsR.string.settings_automation_flow),
        onBack = onBack,
        tabs = AutomationFlowTab.entries.map { stringResource(it.labelRes) },
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        topBarActions = {
            IconButton(onClick = onCreate) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(AutomationFlowTab.entries[selectedTab].createRes),
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        },
    ) { page ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Dimens.pageSideInset),
            propagateMinConstraints = true,
        ) {
            content(AutomationFlowTab.entries[page])
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AutomationFlowScreenPreview() {
    MineChatTheme {
        AutomationFlowContent(AutomationFlowTab.Automation.ordinal, {}, {}, {}) { tab ->
            val emptyRes = when (tab) {
                AutomationFlowTab.Automation -> AutomationR.string.automation_empty
                AutomationFlowTab.Flow -> FlowR.string.flow_empty
            }
            EmptyStateHint(stringResource(emptyRes))
        }
    }
}
