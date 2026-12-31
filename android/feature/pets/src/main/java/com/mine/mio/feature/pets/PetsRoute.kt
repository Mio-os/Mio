package com.mine.mio.feature.pets

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.pets.engine.PetSpriteFrameState
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.feature.pets.overlay.PetOverlayController
import com.mine.mio.feature.pets.overlay.PetOverlayPhase
import com.mine.mio.feature.pets.pack.PetPackStore
import com.mine.mio.feature.pets.runtime.InteractiveClips
import com.mine.mio.feature.pets.runtime.PetRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.koin.compose.koinInject

@Composable
fun PetsRoute(bottomInset: Dp, tabVisible: Boolean, onModels: () -> Unit, onConfig: () -> Unit) {
    val configuration = koinInject<PetConfiguration>()
    val overlay = koinInject<PetOverlayController>()
    val packStore = koinInject<PetPackStore>()
    koinInject<PetRuntime>() // 确保双宿主运行时已挂载至 controller
    val catalog by configuration.catalog.collectAsStateWithLifecycle()
    val status by overlay.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val foreground = tabVisible && LocalNavForeground.current
    val launchKey = catalog.launchKey()
    var askPermission by rememberSaveable { mutableStateOf(false) }
    var requestedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var returned by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { returned = true }

    val preview = rememberPetPreviewState(packStore, catalog.model?.path, active = foreground)

    LaunchedEffect(returned, foreground, catalog.loaded, launchKey) {
        if (!returned || !catalog.loaded) return@LaunchedEffect
        if (shouldResumePetStart(requestedKey, launchKey, foreground, Settings.canDrawOverlays(context))) {
            overlay.start()
        }
        requestedKey = null
        returned = false
    }

    PetsScreen(
        catalog = catalog,
        status = status,
        previewFrame = preview.frame,
        previewLine = preview.line,
        bottomInset = bottomInset,
        onPokePreview = preview.onPoke,
        onModels = { if (foreground) onModels() },
        onConfig = { if (foreground) onConfig() },
        onToggle = {
            if (foreground) {
                val settings = catalog.settings
                when {
                    status.phase == PetOverlayPhase.Running -> overlay.stop()
                    !catalog.loaded -> Unit
                    catalog.model == null -> onModels()
                    launchKey == null || !settings.anyHostEnabled -> onConfig()
                    settings.showOutsideApp && !Settings.canDrawOverlays(context) -> askPermission = true
                    else -> overlay.start()
                }
            }
        },
    )
    if (foreground && askPermission) {
        ConfirmDialog(
            title = "允许悬浮窗",
            message = "已开启应用外显示，请允许 Mio 显示在其他应用上层。",
            confirmLabel = "去授权",
            onDismiss = { askPermission = false },
            onConfirm = {
                askPermission = false
                requestedKey = launchKey
                if (requestedKey != null) {
                    try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    } catch (_: ActivityNotFoundException) {
                        requestedKey = null
                        overlay.reportFailure("系统未提供悬浮窗授权页")
                    }
                }
            },
        )
    }
}

private data class PetPreviewUi(
    val frame: PetSpriteFrameState<Bitmap>,
    val line: String?,
    val onPoke: () -> Unit,
)

@Composable
private fun rememberPetPreviewState(store: PetPackStore, packPath: String?, active: Boolean): PetPreviewUi {
    var loaded by remember { mutableStateOf<LoadedPetPack<Bitmap>?>(null) }
    var clipId by remember { mutableStateOf(PetClipId.Idle) }
    var pokeNonce by remember { mutableLongStateOf(0L) }
    var line by remember { mutableStateOf<String?>(null) }
    var frameState by remember { mutableStateOf(PetSpriteFrameState<Bitmap>()) }

    LaunchedEffect(packPath) {
        val next = try {
            store.load(packPath, PreviewEdgePx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("Pets", "加载桌宠预览动画包失败: path=$packPath", e)
            null
        }
        if (!isActive) {
            next?.recycle()
            return@LaunchedEffect
        }
        val old = loaded
        // 先切断旧帧引用再回收旧 Bitmap，避免 Android 10 HWUI 在过渡帧绘制已 recycle 位图崩溃
        val initialFrame = next?.clipFor(PetClipId.Idle)?.frames?.firstOrNull()
        frameState = if (initialFrame != null) {
            PetSpriteFrameState(initialFrame, PetClipId.Idle, revision = frameState.revision + 1)
        } else {
            PetSpriteFrameState(revision = frameState.revision + 1)
        }
        loaded = next
        clipId = PetClipId.Idle
        line = null
        old?.recycle()
    }
    DisposableEffect(Unit) {
        onDispose {
            frameState = PetSpriteFrameState(revision = frameState.revision + 1)
            loaded?.recycle()
            loaded = null
        }
    }
    LaunchedEffect(loaded, clipId, pokeNonce, active) {
        val pack = loaded ?: return@LaunchedEffect
        val clip = pack.clipFor(clipId)
        if (clip.frames.isEmpty()) return@LaunchedEffect
        var idx = 0
        var rev = frameState.revision
        if (!active) {
            frameState = PetSpriteFrameState(clip.frames.first(), clip.id, revision = ++rev)
            return@LaunchedEffect
        }
        while (isActive) {
            frameState = PetSpriteFrameState(clip.frames[idx], clip.id, revision = ++rev)
            delay(clip.frameDurationMs)
            idx++
            if (idx >= clip.frames.size) {
                if (clip.loop) {
                    idx = 0
                } else {
                    clipId = PetClipId.Idle
                    delay(PreviewLineLingerMs)
                    line = null
                    break
                }
            }
        }
    }
    return PetPreviewUi(frameState, line) {
        val pack = loaded ?: return@PetPreviewUi
        val candidates = InteractiveClips.filter { it in pack.clips }
        val next = if (candidates.isNotEmpty()) candidates.random() else PetClipId.Poke
        clipId = next
        line = pack.randomLine(next) ?: pack.randomLine(PetClipId.Poke)
        pokeNonce++
    }
}

private const val PreviewEdgePx = 256
private const val PreviewLineLingerMs = 1_200L
