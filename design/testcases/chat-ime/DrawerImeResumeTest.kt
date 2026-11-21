package com.mine.minechat.feature.chat

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.feature.chat.component.AssistantSwitcher
import com.mine.minechat.feature.chat.component.SessionDrawerList
import com.mine.minechat.feature.chat.composer.ComposerBar
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** 重放开抽屉时隐藏 IME、保留编辑焦点的版本。运行入口见同目录 README。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi-finger", shadows = [NoImeSnapshotWindowManager::class])
class DrawerImeResumeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val input = FocusRequester()
    private lateinit var focus: FocusManager
    private lateinit var inputMode: InputModeManager
    private lateinit var host: View
    private lateinit var drawer: DrawerState
    private lateinit var scope: CoroutineScope
    private var hides = 0

    @Before fun mount() {
        startKoin {
            androidContext(compose.activity.applicationContext)
            modules(repositoryModule)
        }
        compose.setContent {
            MineChatTheme {
                focus = LocalFocusManager.current
                inputMode = LocalInputModeManager.current
                host = LocalView.current
                drawer = rememberDrawerState(DrawerValue.Closed)
                scope = rememberCoroutineScope()
                val keyboard = checkNotNull(LocalSoftwareKeyboardController.current)
                // 保留 ChatScreen 的原始开屉行为，使复现场景可以独立重跑。
                LaunchedEffect(drawer) {
                    snapshotFlow { drawer.targetValue }.collect { target ->
                        if (target == DrawerValue.Open) {
                            keyboard.hide()
                            hides++
                        }
                    }
                }
                ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                    Column(Modifier.fillMaxWidth(0.8f).fillMaxHeight()) {
                        AssistantSwitcher(emptyList(), null, {})
                        SessionDrawerList(
                            items = listOf(SessionListItem.Item(ChatSession("repro", "复现"))),
                            selectedSessionId = "repro", multiSelectMode = false, selectedIds = emptySet(),
                            onToggleSelect = {}, onEnterMultiSelect = {}, onSessionClick = {}, onDeleteRequest = {},
                            scrollIndex = 0, scrollOffset = 0, onScrolled = { _, _ -> },
                        )
                    }
                }) {
                    ComposerBar(draft = "", modifier = Modifier.focusRequester(input))
                }
            }
        }
    }

    @After fun close() = stopKoin()

    @Test fun immediateReturn() = resumeAfter(0)
    @Test fun delayedReturn() = resumeAfter(107_000)
    @Test fun delayedReturnAfterEndingEditing() = resumeAfter(107_000, clearOnOpen = true)

    private fun resumeAfter(backgroundMillis: Long, clearOnOpen: Boolean = false) {
        compose.runOnIdle {
            assertEquals(InputMode.Touch, inputMode.inputMode)
            assertTrue(input.requestFocus())
        }
        compose.runOnIdle {
            assertEditor()
            scope.launch { drawer.open() }
        }
        compose.runOnIdle {
            assertTrue(drawer.isOpen)
            assertEquals(1, hides)
            assertEditor()
            if (clearOnOpen) focus.clearFocus()
        }
        if (clearOnOpen) compose.runOnIdle { assertNoEditor() }

        val scenario = compose.activityRule.scenario
        val original = compose.activity
        scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(Lifecycle.State.CREATED, scenario.state)
        ShadowSystemClock.advanceBy(Duration.ofMillis(backgroundMillis))
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle {
            assertSame(original, compose.activity)
            assertTrue(drawer.isOpen)
            assertEquals(1, hides)
            if (clearOnOpen) assertNoEditor() else assertEditor()
            val ordinary = android36ImeReason(host, forwardNavigation = false)
            val forward = android36ImeReason(host, forwardNavigation = true)
            if (clearOnOpen) {
                assertEquals("HIDE_UNSPECIFIED_WINDOW", ordinary)
                assertEquals("HIDE_UNSPECIFIED_WINDOW", forward)
            } else {
                assertNull("Ordinary window focus gain", ordinary)
                assertEquals("SHOW_AUTO_EDITOR_FORWARD_NAV", forward)
            }
            println("IME_RESUME backgroundMs=$backgroundMillis hides=$hides editor=${host.onCheckIsTextEditor()} ordinary=$ordinary forward=$forward")
        }
    }

    private fun assertEditor() {
        assertTrue("Compose reports an active editor", host.onCheckIsTextEditor())
        val info = EditorInfo()
        val connection = host.onCreateInputConnection(info)
        assertNotNull("IME can bind to the editor", connection)
        val chatInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        assertEquals(chatInputType, info.inputType)
        connection?.closeConnection()
    }

    private fun assertNoEditor() {
        assertFalse(host.onCheckIsTextEditor())
        assertNull(host.onCreateInputConnection(EditorInfo()))
    }
}
