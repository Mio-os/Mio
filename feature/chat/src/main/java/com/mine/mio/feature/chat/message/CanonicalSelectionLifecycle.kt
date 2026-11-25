package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.flow.collectLatest

// SelectionContainer does not add subselections when Lazy rows register later.
// Keep the same document range, then ask its public API to update actual native
// subselections after a registrar change. No hidden Selection/registrar APIs.
@Composable
internal fun MaintainCanonicalNativeSelection(state: MessageInteractionState) {
    val owner = state.active as? MessageInteraction.Selecting ?: return
    LaunchedEffect(state.selection, owner) {
        val selection = state.selection
        var registered: List<AnnotatedString> = emptyList()
        snapshotFlow { owner.textRegistrationRevision to selection.selectedTexts }.collectLatest { (_, selected) ->
            val source = canonicalSelectedSpan(owner, selected)
            // First placement can precede the native registrar's layout. It also
            // gives a newer handle edit precedence over this pending reprojection.
            withFrameNanos { }
            if (state.active !== owner) return@collectLatest
            val current = selection.selectedTexts
            val currentSource = if (current === selected) source else canonicalSelectedSpan(owner, current)
            val texts = selection.getSelectableTexts()
            if (texts == registered) return@collectLatest
            registered = texts
            if (current.isEmpty()) return@collectLatest
            if (owner.isWhole(selection)) {
                owner.selectAll(selection)
            } else {
                val range = currentSource?.let { canonicalNativeRange(owner, it, texts) } ?: return@collectLatest
                selection.select(range)
            }
        }
    }
}
