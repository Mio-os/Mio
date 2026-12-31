package com.mine.mio.core.mediaview

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.MioTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaVideoPreviewGuardTest {

    @get:Rule
    val compose = createComposeRule()

    private class SpyLifecycle : Lifecycle() {
        var addObserverCount: Int = 0
            private set
        var removeObserverCount: Int = 0
            private set

        override val currentState: State = State.RESUMED

        override fun addObserver(observer: LifecycleObserver) {
            addObserverCount += 1
        }

        override fun removeObserver(observer: LifecycleObserver) {
            removeObserverCount += 1
        }
    }

    @Test
    fun t15_mediaVideoPreviewGuardsBackgroundNavForegroundBeforePlayerAndDialogMount() {
        val spyLifecycle = SpyLifecycle()
        val spyOwner = object : LifecycleOwner {
            override val lifecycle: Lifecycle = spyLifecycle
        }
        val dummyVideo = File(RuntimeEnvironment.getApplication().cacheDir, "t15-video-guard-absent.mp4")
        var foreground by mutableStateOf(false)

        compose.setContent {
            CompositionLocalProvider(
                LocalNavForeground provides foreground,
                LocalLifecycleOwner provides spyOwner,
            ) {
                MioTheme {
                    MediaVideoPreview(file = dummyVideo, close = {})
                }
            }
        }
        compose.waitForIdle()

        assertEquals(
            "LocalNavForeground=false must return before ExoPlayer creation and Lifecycle observer registration",
            0,
            spyLifecycle.addObserverCount,
        )
        for (label in listOf("关闭", "播放", "暂停", "重播", "无法播放本地视频")) {
            assertEquals(
                "LocalNavForeground=false must not mount MediaVideoPreview dialog control `$label`",
                0,
                compose.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().size,
            )
        }

        // Foreground control: mounting when LocalNavForeground=true registers player lifecycle and shows close button,
        // then switching back to false disposes player and unmounts the dialog cleanly.
        compose.runOnIdle { foreground = true }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithText("关闭", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("关闭", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            "Foreground MediaVideoPreview must register Lifecycle observer for ExoPlayer",
            spyLifecycle.addObserverCount >= 1,
        )

        compose.runOnIdle { foreground = false }
        compose.waitForIdle()
        assertEquals(
            "Returning to LocalNavForeground=false must unmount MediaVideoPreview dialog",
            0,
            compose.onAllNodesWithText("关闭", useUnmergedTree = true).fetchSemanticsNodes().size,
        )
        assertTrue(
            "Returning to LocalNavForeground=false must dispose ExoPlayer and remove Lifecycle observer",
            spyLifecycle.removeObserverCount >= 1,
        )
    }
}
