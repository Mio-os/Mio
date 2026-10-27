package com.mine.minechat.feature.chat.composer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forTypeOrDefault
import com.mine.minechat.feature.chat.attachments.cameraPart
import com.mine.minechat.feature.chat.attachments.discardPendingFile
import com.mine.minechat.feature.chat.attachments.importContentUris
import com.mine.minechat.feature.chat.attachments.newCameraFile
import kotlinx.coroutines.launch
import java.io.File

/**
 * 输入胶囊弹窗 = **配置弹窗**，内含两级页（见 [ConfigSheetPager]）：
 *  - 主格栅页（[AttachSheetMain]）：附件三按钮 + 配置区七块；
 *  - 「思考」详情页：**长按**思考块右滑进入——模板 / 档位表 / 选中位整包编辑本会话快照；
 *  - 「参数」详情页：**单击**参数块右滑进入——温度 / Top-p（原「采样」弹窗的形态替换）。
 *
 * 跳转型点击（绑定页已内化；工具去向选定 / 子代理 / 立即压缩）仍由主格栅先收弹窗再导航；
 * 记忆点文件 2026-10-27 起禁止路由——弹窗内左滑进编辑页（[memoryEditPage]）。
 * 思考档位直切（短按）不收弹窗（即时生效、连续调档不折腾）。
 */
@Composable
internal fun AttachSheet(
    show: Boolean,
    onPicked: (List<ChatMessagePart>) -> Unit,
    onDismiss: () -> Unit,
    /** 当前生效协议（思考配置按协议各存一份，见 [ConfigSection]）；null = 协议未知 ⇒ 页面按 OpenAI 兜底。 */
    providerType: ProviderType? = null,
    onThinkingSelect: (Int) -> Unit = {},
    /** 「思考」详情页整包回传（模板 / 档位表 / 选中位）：分流写见宿主。 */
    onThinkingConfigChange: (ThinkingConfig) -> Unit = {},
    onCompressParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit = { _, _ -> },
    /** 压缩模型候选（CHAT 型；配置弹窗「模型」分区，2026-10-27 会话入口接入）。 */
    compressModels: List<ModelInfo> = emptyList(),
    /** 压缩模型直切（空串 = 解绑，回落聊天模型）。 */
    onCompressModelChange: (String) -> Unit = {},
    /** 参数（温度 / Top-p）：会话私有配置（2026-10-26），null = 关闭。 */
    onSamplingChange: (temperature: Float?, topP: Float?) -> Unit = { _, _ -> },
    onCompressNow: () -> Unit = {},
    /** 注入页 VM（在 ComposerBar 层创建，弹窗只显示；2026-10-26 绑定页重构）。 */
    promptModeViewModel: PromptModeViewModel? = null,
    /**
     * 「工具」详情页内容（0 = 本地工具 / 1 = MCP）。
     * 工具内容住 `feature:tools`、本弹窗住 `feature:chat`，架构禁止 feature 互依赖 ⇒ 由 **app 薄壳注入**。
     */
    toolsPage: @Composable (Int, SessionConfig?) -> Unit = { _, _ -> },
    /** 会话记忆页内容（app 薄壳注入：记忆内容住 feature:memory，禁止 feature 互依赖）。 */
    memoryPage: @Composable (onBack: () -> Unit, onOpenFile: (String, String, MemoryCategory) -> Unit) -> Unit = { _, _ -> },
    /**
     * 记忆文件编辑页内容（app 薄壳注入；2026-10-27 用户令：禁止路由，点文件**继续向左**留在本弹窗）。
     * 参数 = (文件名, 类别, 会话 id, 返回)。
     */
    memoryEditPage: @Composable (String, MemoryCategory, String, () -> Unit) -> Unit = { _, _, _, _ -> },
    /** 子代理详情页：点行 → 收弹窗并进子代理会话页（app 壳接线）。 */
    onOpenSubagent: (String) -> Unit = {},
    /** 子代理会话列表 VM（在 ComposerBar 层创建，弹窗只负责显示；2026-10-26 收编原独立 sheet）。 */
    subagentViewModel: SubagentViewModel? = null,
    /** 生效配置快照（#47：会话 config 优先，新聊天态回退助手当前值；配置区值源）。 */
    effectiveConfig: SessionConfig? = null,
    /** 当前会话直接子会话数（子代理 tile 值）。 */
    subagentCount: Int = 0,
) {
    val pickers = rememberAttachPickers(onPicked = onPicked, onDismiss = onDismiss)

    if (show) {
        // 页状态随弹窗生命期：关掉再开一律回主格栅（详情页不是常驻态）
        var page by remember { mutableStateOf(ConfigSheetPage.Main) }
        // 记忆编辑目标（MemoryEdit 页内容源）：点文件置位、返回记忆页清位
        var memoryEditTarget by remember { mutableStateOf<MemoryEditTarget?>(null) }
        val type = providerType ?: ProviderType.OpenAI
        val thinking = effectiveConfig?.thinking?.forTypeOrDefault(type) ?: type.defaultThinking()

        ModalBottomSheet(onDismissRequest = onDismiss) {
            ConfigSheetPager(
                page = page,
                onPageChange = { page = it },
                main = {
                    AttachSheetMain(
                        onCamera = pickers.onCamera,
                        onGallery = pickers.onGallery,
                        onFile = pickers.onFile,
                        providerType = providerType,
                        effectiveConfig = effectiveConfig,
                        subagentCount = subagentCount,
                        onThinkingSelect = onThinkingSelect,
                        onThinkingLongClick = { page = ConfigSheetPage.Thinking },
                        onParamsClick = { page = ConfigSheetPage.Params },
                        onCompressParamsChange = onCompressParamsChange,
                        // 与跳转型点击同款先收弹窗：压缩结果只有底部 Snackbar 一条回音，弹窗不关就挡着看不见
                        onCompressNow = { onDismiss(); onCompressNow() },
                        // 绑定 = 页内左滑进「注入」详情页（直接看当前绑定；原 PromptModeSheet 已退役）
                        onBindingClick = { page = ConfigSheetPage.Inject },
                        // 工具 = 页内左滑进详情页（默认本地工具页签），不再收弹窗跳整页路由
                        onToolsClick = { page = ConfigSheetPage.Tools },
                        // 记忆 = 页内左滑进「记忆」详情页（原整页路由 SessionMemoryRoute 退役）
                        onMemoryClick = { page = ConfigSheetPage.Memory },
                        // 子代理 = 页内左滑进详情页（不再叠一层独立弹窗）
                        onSubagentClick = { page = ConfigSheetPage.Subagents },
                    )
                },
                thinking = {
                    ThinkingDetailPage(
                        thinking = thinking,
                        type = type,
                        onChange = onThinkingConfigChange,
                        onBack = { page = ConfigSheetPage.Main },
                    )
                },
                params = {
                    ParamsDetailPage(
                        temperature = effectiveConfig?.temperature,
                        topP = effectiveConfig?.topP,
                        compressModelId = effectiveConfig?.compressModelId.orEmpty(),
                        compressModels = compressModels,
                        onParamsChange = onSamplingChange,
                        onCompressModelChange = onCompressModelChange,
                        onBack = { page = ConfigSheetPage.Main },
                    )
                },
                tools = {
                    ToolsDetailPage(
                        onBack = { page = ConfigSheetPage.Main },
                        // 弹窗手里已有生效快照 ⇒ 一并给内容页兜底（弹窗是独立窗口，VM 流首帧可能未到）
                        content = { tab -> toolsPage(tab, effectiveConfig) },
                    )
                },
                inject = {
                    promptModeViewModel?.let { vm ->
                        val cfg by vm.effectiveConfig.collectAsStateWithLifecycle()
                        val presetList by vm.presets.collectAsStateWithLifecycle()
                        val books by vm.worldBooks.collectAsStateWithLifecycle()
                        val regexes by vm.regexScripts.collectAsStateWithLifecycle()
                        InjectDetailPage(
                            config = cfg,
                            presets = presetList,
                            worldBooks = books,
                            regexScripts = regexes,
                            onSelectMode = vm::select,
                            onSelectPreset = vm::selectPreset,
                            onSelectWorldBook = vm::selectWorldBook,
                            onClearWorldBook = vm::clearWorldBook,
                            onSelectRegex = vm::selectRegex,
                            onClearRegex = vm::clearRegex,
                            onBack = { page = ConfigSheetPage.Main },
                        )
                    }
                },
                memory = {
                    memoryPage(
                        { page = ConfigSheetPage.Main },
                        // 点文件 = 弹窗内继续向左滑进编辑页（2026-10-27 用户令：禁止路由）
                        { sid, name, category ->
                            memoryEditTarget = MemoryEditTarget(name, category, sid)
                            page = ConfigSheetPage.MemoryEdit
                        },
                    )
                },
                memoryEdit = {
                    memoryEditTarget?.let { target ->
                        memoryEditPage(target.name, target.category, target.sessionId) {
                            memoryEditTarget = null
                            page = ConfigSheetPage.Memory
                        }
                    }
                },
                subagents = {
                    // VM 在 ComposerBar 层创建（弹窗是独立窗口）；点行 = 收弹窗 → 进子代理会话页
                    subagentViewModel?.let { vm ->
                        SubagentsDetailPage(
                            viewModel = vm,
                            onBack = { page = ConfigSheetPage.Main },
                            onOpen = { id -> onDismiss(); onOpenSubagent(id) },
                        )
                    }
                },
            )
        }
    }
}

/** 附件选取动作三件套（[rememberAttachPickers] 的返回载体）。 */
internal class AttachPickers(
    val onCamera: () -> Unit,
    val onGallery: () -> Unit,
    val onFile: () -> Unit,
)

/** 记忆编辑目标（`ConfigSheetPage.MemoryEdit` 页的内容源）：点文件置位、返回记忆页清位。 */
private data class MemoryEditTarget(
    val name: String,
    val category: MemoryCategory,
    val sessionId: String,
)

/**
 * 附件选取三件套：相机（权限 → 待发文件 → 系统相机）/ 图库（图片多选）/ 文件（任意多选）。
 * 选完素材立即读进**待发目录**（cacheDir/pending，见 attachments/AttachmentFiles.kt 的两段式说明），
 * 按 mime 自动甄别为 Image / Document 回调 [onPicked] 并收弹窗；取消（空结果）不收，弹窗保持待手动下滑关闭。
 * 「文件」里选到图片也自动归为图片附件。
 * 拍照取消 / 拍摄失败：当场把已写出的待发文件丢掉，不留在磁盘上。
 */
@Composable
private fun rememberAttachPickers(
    onPicked: (List<ChatMessagePart>) -> Unit,
    onDismiss: () -> Unit,
): AttachPickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 相机：待发目录里的一个待写文件 → FileProvider 拉起系统相机 → 拍成即成为附件（无需再复制）
    var cameraSource by remember { mutableStateOf<File?>(null) }

    val takePictureLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val src = cameraSource
            cameraSource = null
            if (src == null) return@rememberLauncherForActivityResult
            scope.launch {
                // 只有真正拍到照片（success 且文件非空）才收回；取消/失败则当场丢弃待发文件并保持弹窗
                val part = if (success) cameraPart(src) else null
                if (part != null) {
                    onPicked(listOf(part))
                    onDismiss()
                } else {
                    discardPendingFile(context, src)
                }
            }
        }
    // 相机启动：在待发目录里开一个待写文件 + FileProvider 拉起系统相机（lambda 先声明，供下方权限回调后置调用）
    val launchCamera: () -> Unit = {
        val file = newCameraFile(context)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraSource = file
        takePictureLauncher.launch(uri)
    }
    // 相机权限：通过后再拉起相机
    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) launchCamera()
        }
    // 图库：仅图片，多选
    val galleryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            scope.launch {
                val parts = importContentUris(context, uris)
                // 选到图才收回；直接返回（空列表）不收回，弹窗保持
                if (parts.isNotEmpty()) {
                    onPicked(parts)
                    onDismiss()
                }
            }
        }
    // 文件：任意类型多选；importContentUris 按 mime 自动甄别，选到图片即归为图片附件
    val fileLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            scope.launch {
                val parts = importContentUris(context, uris)
                // 选到文件才收回；直接返回（空列表）不收回，弹窗保持
                if (parts.isNotEmpty()) {
                    onPicked(parts)
                    onDismiss()
                }
            }
        }

    return AttachPickers(
        onCamera = {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) launchCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        },
        onGallery = { galleryLauncher.launch("image/*") },
        onFile = { fileLauncher.launch(arrayOf("*/*")) },
    )
}
