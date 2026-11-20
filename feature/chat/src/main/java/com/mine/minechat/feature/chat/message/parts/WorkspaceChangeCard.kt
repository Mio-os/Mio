package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.domain.workspace.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

private val ChangeWorkspaceWidth = 72.dp
private const val PathPage = 3
internal fun nextChangePage(shown: Int, total: Int) = (total - shown).coerceIn(0, PathPage)

@Composable
internal fun WorkspaceChangeCards(sessionId: String, replyId: String, ids: List<String>, readOnly: Boolean, modifier: Modifier = Modifier) {
    val history = remember { GlobalContext.getOrNull()?.getOrNull<WorkspaceChanges>() } ?: return
    val anchor = remember(sessionId, replyId) { ChangeAnchor(sessionId, replyId) }
    var cards by remember(anchor) { mutableStateOf(emptyList<ChangeCard>()) }
    var pending by remember(anchor) { mutableStateOf<String?>(null) }
    var error by remember(anchor) { mutableStateOf<String?>(null) }
    var detail by remember(anchor) { mutableStateOf<Pair<ChangeRef, ChangeFile>?>(null) }
    val scope = rememberCoroutineScope()
    suspend fun reload() {
        val fresh = history.cards(anchor, PathPage).filter { it.ref.changeSetId in ids }
        cards = fresh.map { card ->
            val shown = cards.firstOrNull { it.ref == card.ref }?.files
            if (shown != null && shown.size > card.files.size) card.copy(files = shown) else card
        }
    }
    LaunchedEffect(anchor, ids) {
        try { reload() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "无法读取变更记录" }
    }
    cards.forEach { card ->
        key(card.ref) {
            ChangeCardBody(card, readOnly, pending == card.ref.changeSetId, modifier, { detail = card.ref to it }, onMore = {
                scope.launch {
                    val offset = card.files.size
                    val extra = try { history.page(card.ref, offset, PathPage) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "无法读取变更记录"; return@launch }
                    cards = cards.map { if (it.ref == card.ref && it.files.size == offset) it.copy(files = it.files + extra) else it }
                }
            }) {
                if (pending == null) {
                    pending = card.ref.changeSetId
                    scope.launch {
                        try {
                            error = history.undo(card.ref)
                            reload()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "无法读取变更记录" }
                        finally { pending = null }
                    }
                }
            }
        }
    }
    detail?.let { (ref, row) ->
        val text by produceState("", ref, row) {
            value = try { history.detail(ref, row.path) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { e.message ?: "无法读取历史差异" }
        }
        AlertDialog(onDismissRequest = { detail = null }, title = { Text(row.path) },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton({ detail = null }) { Text("关闭") } })
    }
    error?.let { reason -> AlertDialog(onDismissRequest = { error = null }, text = { Text(reason) },
        confirmButton = { TextButton({ error = null }) { Text("关闭") } }) }
}

@Composable
private fun ChangeCardBody(card: ChangeCard, readOnly: Boolean, busy: Boolean, modifier: Modifier,
    onFile: (ChangeFile) -> Unit, onMore: () -> Unit, onUndo: () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.animateContentSize().padding(Dimens.spacingM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(when {
                        card.fileCount > 0 -> "已编辑 ${card.fileCount} 个文件"
                        card.files.any { it.kind == "conflict" } -> "变更待核对"
                        else -> "已更改目录"
                    },
                        style = MaterialTheme.typography.titleSmall)
                    ChangeCounts(card.additions, card.deletions)
                }
                Text(card.workspace, Modifier.widthIn(max = ChangeWorkspaceWidth), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = onUndo, enabled = !busy && !readOnly && !card.undone && !card.deleted) {
                    Text(when { card.undone -> "已撤销"; card.deleted -> "原工作区已删除"; busy -> "撤销中"; else -> "撤销" })
                }
            }
            HorizontalDivider()
            card.files.forEach { row ->
                Row(Modifier.fillMaxWidth().clickable { onFile(row) }.padding(vertical = Dimens.spacingS),
                    verticalAlignment = Alignment.CenterVertically) {
                    val path = row.previousPath?.let { "$it → ${row.path}" } ?: row.path
                    Text(path, Modifier.weight(1f).padding(end = Dimens.spacingS), maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodySmall)
                    when (row.kind) {
                        "conflict" -> Text("待核对", style = MaterialTheme.typography.labelSmall)
                        "binary" -> Text("二进制", style = MaterialTheme.typography.labelSmall)
                        "directory" -> Text("目录", style = MaterialTheme.typography.labelSmall)
                        else -> ChangeCounts(row.added, row.removed)
                    }
                }
            }
            val more = nextChangePage(card.files.size, card.entryCount)
            if (more > 0) TextButton(onClick = onMore) { Text("展开更多（$more 个）") }
        }
    }
}

@Composable
private fun ChangeCounts(added: Int, removed: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Text("+$added", color = MaterialTheme.extendColors.green8, style = MaterialTheme.typography.labelSmall)
        Text("-$removed", color = MaterialTheme.extendColors.red8, style = MaterialTheme.typography.labelSmall)
    }
}

@Preview
@Composable
private fun ChangeCardPreview() {
    ChangeCardBody(ChangeCard(ChangeRef(ChangeAnchor("s", "r"), "c"), "A", false, false,
        listOf(ChangeFile("notes/a.txt", added = 2, removed = 1))), false, false, Modifier, {}, {}, {})
}
