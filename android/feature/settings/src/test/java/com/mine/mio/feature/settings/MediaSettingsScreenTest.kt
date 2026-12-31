package com.mine.mio.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.LocalAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.GalleryImageStorage
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.model.Provider
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 媒体中转 R2 直连交互回归（Robolectric / JVM）：
// 覆盖连接中态、失败透出真实原因+红条+草稿留存、退出重进不丢草稿、以及成功后绿条+清明文密钥。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class MediaSettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() = R2MediaDraft.clearForTest()

    @After
    fun tearDown() = R2MediaDraft.clearForTest()

    @Test
    fun `R2连接中显示进度且失败透出具体原因并保留草稿跨返回不丢失`() {
        val gate = CompletableDeferred<Unit>()
        val errorText = "R2 鉴权失败（HTTP 403），请检查密钥与桶权限"
        val repo = FakeMediaRepository(onConnect = { _, _, _, _ ->
            gate.await()
            error(errorText)
        })
        val snackbar = AppSnackbarState()
        R2MediaDraft.endpoint = "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com"
        R2MediaDraft.bucket = "mio-media"
        R2MediaDraft.accessKey = "AKIA_TEST"
        R2MediaDraft.secret = "SECRET_TEST"

        var showPage by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalAppSnackbarState provides snackbar) {
                    Box(Modifier.fillMaxSize()) {
                        if (showPage) MediaSettingsRouteContent(onBack = { showPage = false }, repository = repo)
                        AppSnackbarHost(state = snackbar, placement = AppSnackbarPlacement.Top)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(200L)

        compose.onNodeWithText("连接并使用 R2").performClick()
        compose.mainClock.advanceTimeBy(100L)
        compose.onNodeWithText("连接中…").assertIsDisplayed()

        gate.complete(Unit)
        compose.mainClock.advanceTimeBy(400L)

        // 同时出现在按钮下方就地错误文本与顶部全局红条
        compose.onAllNodesWithText(errorText).assertCountEquals(2)

        // 退出页面再重进，草稿全部保留
        compose.mainClock.autoAdvance = true
        showPage = false
        compose.waitForIdle()
        showPage = true
        compose.waitForIdle()

        assertEquals("mio-media", R2MediaDraft.bucket)
        assertEquals("AKIA_TEST", R2MediaDraft.accessKey)
        assertEquals("SECRET_TEST", R2MediaDraft.secret)
        compose.onNodeWithText("mio-media").assertIsDisplayed()
    }

    @Test
    fun `R2连接成功弹绿条并回填规范化端点与清空明文密钥`() {
        val repo = FakeMediaRepository(onConnect = { _, bucket, _, _ ->
            settingsState.value = settingsState.value.copy(
                r2Endpoint = "https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
                r2Bucket = bucket.trim(),
            )
        })
        val snackbar = AppSnackbarState()
        R2MediaDraft.endpoint = "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com/mio-media"
        R2MediaDraft.bucket = "mio-media"
        R2MediaDraft.accessKey = "AKIA_OK"
        R2MediaDraft.secret = "SECRET_OK"

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalAppSnackbarState provides snackbar) {
                    Box(Modifier.fillMaxSize()) {
                        MediaSettingsRouteContent(onBack = {}, repository = repo)
                        AppSnackbarHost(state = snackbar, placement = AppSnackbarPlacement.Top)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(200L)

        compose.onNodeWithText("连接并使用 R2").performClick()
        compose.mainClock.advanceTimeBy(400L)

        compose.onNodeWithText("已连接 R2：mio-media").assertIsDisplayed()
        assertEquals("https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com", R2MediaDraft.endpoint)
        assertEquals("", R2MediaDraft.accessKey)
        assertEquals("", R2MediaDraft.secret)
        compose.onNodeWithText("当前云端存储：R2 · mio-media").assertIsDisplayed()
        compose.onNodeWithText("测试当前连接").assertIsDisplayed()
        compose.onNodeWithText("生成图片同时保存云端副本").assertIsDisplayed()
        compose.onNodeWithText("Access Key ID（已加密保存）").assertIsDisplayed()
        compose.onNodeWithText("Secret Access Key（已加密保存）").assertIsDisplayed()
        compose.onNodeWithText("连接网关").assertDoesNotExist()
    }

    private class FakeMediaRepository(
        private val onConnect: suspend FakeMediaRepository.(String, String, String, String) -> Unit,
    ) : MediaRepository {
        val settingsState = MutableStateFlow(MediaSettings())
        override val settings: StateFlow<MediaSettings> = settingsState
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) =
            onConnect(endpoint, bucket, accessKey, secret)
        override suspend fun testConnection() = Unit
        override suspend fun setCloudOutput(enabled: Boolean) = Unit
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String): Boolean = false
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
        override suspend fun outboundImageUrl(reference: String): String = error("unused")
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String): StoredMediaImage = error("unused")
        override fun images(): Flow<List<MediaImageEntry>> = emptyFlow()
        override suspend fun imageInfo(reference: String): MediaImageInfo = error("unused")
        override fun imageLink(reference: String): Flow<MediaLink?> = emptyFlow()
        override suspend fun refreshImageLink(reference: String): MediaLink = error("unused")
        override suspend fun previewUrl(reference: String): String = error("unused")
        override suspend fun localCopy(reference: String): File? = null
        override suspend fun saveLocal(reference: String): File = error("unused")
        override suspend fun restoreOriginal(reference: String, image: ImageBytes): File = error("unused")
        override fun observeImageStorage(): Flow<GalleryImageStorage> = emptyFlow()
        override suspend fun exportBase64(reference: String, destination: OutputStream) = Unit
    }
}
