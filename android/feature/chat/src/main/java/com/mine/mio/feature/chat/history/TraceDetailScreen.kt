package com.mine.mio.feature.chat.history

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroupSkeleton
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.session.HistoryLine
import com.mine.mio.core.domain.session.SessionHistoryQuery
import com.mine.mio.core.domain.session.TraceActor
import com.mine.mio.core.domain.session.TraceInspection
import com.mine.mio.core.domain.session.TraceRecord
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.compose.koinInject
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioIcons
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
fun TraceDetailScreen(
    sessionId: String,
    recordKey: String,
    fallback: TraceRecord? = null,
    onBack: () -> Unit,
    query: SessionHistoryQuery = koinInject(),
) {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val copyText: (String) -> Unit = remember(context, snackbar) {
        { text ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("trace", text))
            snackbar.show("已复制", AppSnackbarType.Success)
        }
    }

    val (record, loaded) = resolveTraceRecord(sessionId, recordKey, fallback, query)
    var inspection by remember(sessionId, record?.key) { mutableStateOf<TraceInspection?>(null) }
    LaunchedEffect(sessionId, record?.key) {
        val target = record ?: return@LaunchedEffect
        inspection = query.inspect(sessionId, target)
    }

    TraceDetailScreenContent(
        record = record,
        loaded = loaded,
        inspection = inspection,
        onBack = onBack,
        onCopy = copyText,
    )
}

@Composable
private fun resolveTraceRecord(
    sessionId: String,
    recordKey: String,
    fallback: TraceRecord?,
    query: SessionHistoryQuery,
): Pair<TraceRecord?, Boolean> {
    if (fallback != null) return fallback to true
    val stream = remember(query, sessionId) { query.observe(sessionId) }
    val page by stream.collectAsStateWithLifecycle(initialValue = null)
    val found = remember(page, recordKey) { page?.findRecord(recordKey) }
    return found to (found != null || page?.complete == true)
}

@Composable
internal fun TraceDetailScreenContent(
    record: TraceRecord?,
    loaded: Boolean,
    inspection: TraceInspection?,
    onBack: () -> Unit,
    onCopy: (String) -> Unit,
) {
    if (record == null) {
        SettingsPage(title = "轨迹详情", onBack = onBack, contentScrollable = false) {
            com.mine.mio.core.designsystem.component.LoadableListContent(
                loaded = loaded,
                isEmpty = true,
                emptyText = "暂无",
                skeleton = { CardGroupSkeleton(groups = 2, rowsPerGroup = 3) },
            ) {}
        }
        return
    }

    val title = record.pageTitle()
    val hasSnapshotTab = record.hasSnapshotTab()

    if (!hasSnapshotTab) {
        SettingsPage(
            title = title,
            onBack = onBack,
            topBarActions = {
                val allJson = inspection?.rawEvents?.joinToString("\n\n") { it.json }
                if (!allJson.isNullOrBlank()) {
                    MioIconButton(onClick = { onCopy(allJson) }) {
                        Icon(
                            LocalMioIconPack.current.resolve(MioIconKey.Copy),
                            contentDescription = "复制",
                            modifier = Modifier.size(MaterialTheme.mioIcons.lg),
                        )
                    }
                }
            },
        ) {
            TraceOverviewContent(record = record, inspection = inspection, onCopy = onCopy)
        }
        return
    }

    var tab by rememberSaveable(record.key) { mutableIntStateOf(0) }
    SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = listOf("概览", "请求快照"),
        selectedTab = tab,
        onTabSelect = { tab = it },
        topBarActions = {
            val copyTarget = if (tab == 1) {
                inspection?.requestSnapshot ?: inspection?.promptSnapshot
            } else {
                inspection?.rawEvents?.joinToString("\n\n") { it.json }
            }
            if (!copyTarget.isNullOrBlank()) {
                MioIconButton(onClick = { onCopy(copyTarget) }) {
                    Icon(
                        LocalMioIconPack.current.resolve(MioIconKey.Copy),
                        contentDescription = "复制",
                        modifier = Modifier.size(MaterialTheme.mioIcons.lg),
                    )
                }
            }
        },
    ) { page ->
        when (page) {
            0 -> Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = MaterialTheme.mioBaselines.pageSideInset,
                        end = MaterialTheme.mioBaselines.pageSideInset,
                        top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.s,
                        bottom = MaterialTheme.mioBaselines.segmentTabClearance,
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
            ) {
                TraceOverviewContent(record = record, inspection = inspection, onCopy = onCopy)
            }
            else -> TraceSnapshotTabBody(
                inspection = inspection,
                onCopy = onCopy,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TraceDetailScreenPreview() {
    val start = SessionEvent(
        seq = 1, ts = 1_730_000_000_000L, sessionId = "s", type = "request/start",
        payload = buildJsonObject {
            put("model", "claude-sonnet-4"); put("provider", "CLAUDE"); put("hash", "abc")
        },
    )
    val record = TraceRecord(HistoryLine("e1", start), TraceActor.Assistant)
    MioTheme {
        TraceDetailScreenContent(
            record = record,
            loaded = true,
            inspection = TraceInspection(requestSnapshot = """[{"role":"user","content":"你好"}]"""),
            onBack = {},
            onCopy = {},
        )
    }
}
