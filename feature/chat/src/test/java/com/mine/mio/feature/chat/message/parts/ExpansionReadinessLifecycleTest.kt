package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.component.ExpansionReadiness
import com.mine.mio.core.contentui.component.LocalExpansionReadiness
import com.mine.mio.core.contentui.component.ReportExpansionReady
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.ExpansionHandle
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.LocalListAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-mdpi")
class ExpansionReadinessLifecycleTest {
    @get:Rule val compose = createComposeRule()

    @Test fun removingAnAncestorDoesNotCompleteAStillPendingNestedExpansion() {
        val ancestor = ExpansionReadiness()
        val nested = ExpansionReadiness()
        var includeAncestor by mutableStateOf(true)
        var ready by mutableStateOf(false)
        compose.setContent {
            val scopes = if (includeAncestor) listOf(ancestor, nested) else listOf(nested)
            CompositionLocalProvider(LocalExpansionReadiness provides scopes) {
                ReportExpansionReady("unchanged-resource", ready)
                Box(Modifier.width(80.dp).height(80.dp))
            }
        }
        compose.waitForIdle()
        assertFalse(ancestor.ready)
        assertFalse(nested.ready)
        compose.runOnIdle { ancestor.seal(); nested.seal(); includeAncestor = false }
        compose.waitForIdle()
        assertTrue("The removed owner releases only its own registration", ancestor.ready)
        assertFalse("The same unfinished content must still belong to the nested click", nested.ready)
        compose.runOnIdle { ready = true }
        compose.waitForIdle()
        assertTrue(nested.ready)
    }

    @Test fun replacingAnOuterOwnerRetainsTheInnerLeaseAndRegistersTheNewOwner() {
        val first = ExpansionReadiness()
        val second = ExpansionReadiness()
        val nested = ExpansionReadiness()
        var outer by mutableStateOf(first)
        var ready by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalExpansionReadiness provides listOf(outer, nested)) {
                ReportExpansionReady("unchanged-resource", ready)
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { first.seal(); nested.seal(); outer = second }
        compose.waitForIdle()
        assertTrue(first.ready)
        assertFalse(second.ready)
        assertFalse(nested.ready)
        compose.runOnIdle { ready = true }
        compose.waitForIdle()
        assertTrue(second.ready)
        assertTrue(nested.ready)
    }

    @Test fun readinessCompletionWithIdenticalSizeWakesMeasurementAndConsumption() {
        val handle = RecordingHandle()
        val anchor = ListAnchor(onExpansionStart = { handle })
        var opened by mutableStateOf(false)
        var ready by mutableStateOf(false)
        var height = 0
        compose.setContent {
            CompositionLocalProvider(LocalListAnchor provides anchor) {
                val expansion = rememberManualExpansion()
                Column {
                    Text("open", Modifier.clickable { expansion.toggle(true); opened = true })
                    RevealBox(opened, expansion = expansion) {
                        ReportExpansionReady("same-height-resource", ready)
                        Box(Modifier.width(80.dp).height(80.dp).onSizeChanged { height = it.height })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("open").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        assertEquals(80, height)
        assertEquals(1, handle.pending)
        assertTrue(handle.deltas.isEmpty())
        assertEquals(0, handle.finishes)
        compose.runOnIdle { ready = true }
        compose.waitForIdle()
        assertEquals("No size change may be needed to finish", 80, height)
        assertEquals(listOf(80f), handle.deltas)
        assertEquals(1, handle.finishes)
    }

    @Test fun disposingAnUnfinishedResourceReleasesItsRegistration() {
        val scope = ExpansionReadiness()
        var mounted by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalExpansionReadiness provides listOf(scope)) {
                if (mounted) ReportExpansionReady("cancelled-resource", ready = false)
            }
        }
        compose.waitForIdle()
        assertFalse(scope.ready)
        compose.runOnIdle { scope.seal(); mounted = false }
        compose.waitForIdle()
        assertTrue(scope.ready)
    }

    private class RecordingHandle : ExpansionHandle {
        var pending = 0
        var finishes = 0
        val deltas = mutableListOf<Float>()
        override fun onPendingContent() { pending++ }
        override fun onMeasured(deltaPx: Float) { deltas += deltaPx }
        override fun finish() { finishes++ }
        override fun cancel() = Unit
    }
}
