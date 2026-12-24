package com.mine.mio.core.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

// 无障碍桥（Koin single）：服务薄壳 ↔ 工具层之间的唯一通道。
// 服务由系统创建（MobileAccessibilityService 只转发到这里），mobile_* 工具全部经桥操作；
// 服务未连接时工具层统一回可读引导错误（错误契约 = 方案 D8，❌ 前缀归工具层）。
class MobileBridge(private val appContext: Context) {

    @Volatile
    var service: AccessibilityService? = null
        private set

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    // 无障碍事件快照流（mobile_wait_for 的驱动源；使用不可变快照避免读取已被框架回收复用的 AccessibilityEvent）
    data class AccessibilityEventSnapshot(
        val eventType: Int,
        val packageName: String?,
    )

    private val _events = MutableSharedFlow<AccessibilityEventSnapshot>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<AccessibilityEventSnapshot> = _events.asSharedFlow()

    // 前台窗口快照（TYPE_WINDOW_STATE_CHANGED 维护；进程刚起时为空，首个事件后有效）
    @Volatile
    var currentPackage: String = ""
        private set

    @Volatile
    var currentActivity: String = ""
        private set

    // 最近通知/Toast 缓冲（mobile_read_notifications 数据源；服务线程写、工具协程读，锁两端）
    private val notifications = ArrayDeque<NotifiedText>()

    val connected: Boolean get() = service != null

    fun rootNode(): AccessibilityNodeInfo? = service?.rootInActiveWindow

    // 全窗口根（M3 多窗口补全 + API 30+ 多屏副屏支持）：指定 displayId 时优先按 displayId 过滤
    fun allRoots(displayId: Int? = null): List<AccessibilityNodeInfo> {
        val svc = service ?: return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        if (displayId != null && displayId > 0 && android.os.Build.VERSION.SDK_INT >= 30) {
            runCatching {
                svc.windowsOnAllDisplays.get(displayId)?.forEach { window ->
                    window.root?.let { root -> if (out.none { it === root }) out.add(root) }
                }
            }
            if (out.isNotEmpty()) return out
        }
        svc.rootInActiveWindow?.let { active -> out.add(active) }
        runCatching {
            svc.windows.forEach { window ->
                window.root?.let { root -> if (out.none { it === root }) out.add(root) }
            }
        }
        return out
    }

    fun screenSize(): Pair<Int, Int>? = service?.resources?.displayMetrics
        ?.let { it.widthPixels to it.heightPixels }

    // ---- 服务生命周期 ----

    fun onServiceConnected(service: AccessibilityService) {
        this.service = service
        // 运行期强制收窄事件订阅（覆盖升级安装后系统缓存的旧 XML 元数据）：
        // 仅订阅窗口切换与通知事件，不订阅全天候 TYPE_WINDOW_CONTENT_CHANGED 与非重要节点，
        // 杜绝将本机及 Mio 自身的 Compose 树拖入每帧全量无障碍语义比对；节点树查询走按需 allRoots() 快照。
        runCatching {
            service.serviceInfo = service.serviceInfo?.apply {
                eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
                flags = flags and AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS.inv()
            }
        }
        _enabled.value = true
    }

    fun onServiceDisconnected() {
        service = null
        _enabled.value = false
    }

    // 系统设置重查（设置页进入时的兜底真相：覆盖「已启用但服务尚未连上」的窗口期）
    fun refreshEnabledFromSettings() {
        val raw = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return
        val flat = ComponentName(appContext, MobileAccessibilityService::class.java).flattenToString()
        val on = raw.split(':').any { it.equals(flat, ignoreCase = true) }
        when {
            on -> _enabled.value = true
            service == null -> _enabled.value = false
        }
    }

    // ---- 事件面 ----

    fun onEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        val isSelfPackage = pkg == appContext.packageName
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg != null) currentPackage = pkg
                event.className?.let { currentActivity = it.toString() }
                if (isSelfPackage) return
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                if (isSelfPackage) return
                recordNotification(event)
            }
            else -> if (isSelfPackage) return
        }
        _events.tryEmit(
            AccessibilityEventSnapshot(
                eventType = event.eventType,
                packageName = pkg,
            ),
        )
    }

    private fun recordNotification(event: AccessibilityEvent) {
        val payload = event.parcelableData
        val type = if (payload is Notification) "notification" else "toast"
        val text = (payload as? Notification)?.tickerText?.toString()
            ?: event.text.joinToString(" ").trim().ifBlank { null }
            ?: return
        synchronized(notifications) {
            if (notifications.size >= NOTIFICATION_CAP) notifications.removeFirst()
            notifications.addLast(
                NotifiedText(event.packageName?.toString().orEmpty(), text, event.eventTime, type),
            )
        }
    }

    fun takeNotifications(limit: Int, type: String? = null): List<NotifiedText> = synchronized(notifications) {
        notifications.toList()
            .filter { type == null || it.type == type }
            .takeLast(limit)
    }

    // 供系统族工具（list_apps/open_url 等）取应用上下文；这些能力不依赖无障碍
    fun context(): Context = appContext

    // ---- 操作面 ----

    suspend fun tap(x: Int, y: Int): Boolean = gesture { builder ->
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo((x + TAP_MOVE_PX).toFloat(), y.toFloat())
        }
        builder.addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS))
    }

    // 长按（弹出上下文菜单/进入选择模式）；durationMs = 200..3000 缺省 800
    suspend fun longPress(x: Int, y: Int, durationMs: Long): Boolean = gesture { builder ->
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo((x + TAP_MOVE_PX).toFloat(), y.toFloat())
        }
        builder.addStroke(
            GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(LONG_PRESS_MIN_MS, LONG_PRESS_MAX_MS)),
        )
    }

    // direction = 手指移动方向（up = 内容上滚）；distanceRatio = 0.05..1 屏幕边比例
    suspend fun swipe(direction: String, distanceRatio: Float): Boolean {
        val (start, end) = swipeCoords(direction, distanceRatio) ?: return false
        return gesture { builder ->
            val path = Path().apply {
                moveTo(start[0].toFloat(), start[1].toFloat())
                lineTo(end[0].toFloat(), end[1].toFloat())
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0, SWIPE_DURATION_MS))
        }
    }

    // 方向 → 起止坐标（屏幕中心起滑；ADB input swipe 兜底共用此算式）；非法方向/无屏 = null
    fun swipeCoords(direction: String, distanceRatio: Float): Pair<IntArray, IntArray>? {
        val size = screenSize() ?: return null
        val (w, h) = size
        val cx = w / 2
        val cy = h / 2
        val d = distanceRatio.coerceIn(MIN_SWIPE_RATIO, 1f)
        val (dx, dy) = when (direction) {
            "up" -> 0 to -(h * d).toInt()
            "down" -> 0 to (h * d).toInt()
            "left" -> -(w * d).toInt() to 0
            "right" -> (w * d).toInt() to 0
            else -> return null
        }
        return intArrayOf(cx, cy) to intArrayOf(cx + dx, cy + dy)
    }

    fun globalAction(action: Int): Boolean =
        service?.performGlobalAction(action) ?: false

    // ---- 剪贴板（系统族能力，不依赖无障碍；强制切主线程执行，避免无 Looper 后台线程 / Rust JNI 线程抛异常） ----
    // 读取注意：Android 10+ 只有前台应用/默认输入法可读——Agent 后台操作其他 App 时读取会被系统拦
    fun clipboardText(): String? = runOnMainSync(defaultValue = null) {
        clipboardManager().primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.text
            ?.toString()
    }

    fun setClipboardText(text: String) {
        runOnMainSync(defaultValue = Unit) {
            clipboardManager().setPrimaryClip(ClipData.newPlainText("mio", text))
        }
    }

    private fun <T> runOnMainSync(defaultValue: T, block: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return runCatching(block).getOrDefault(defaultValue)
        }
        val ref = java.util.concurrent.atomic.AtomicReference(defaultValue)
        val latch = java.util.concurrent.CountDownLatch(1)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                ref.set(runCatching(block).getOrDefault(defaultValue))
            } finally {
                latch.countDown()
            }
        }
        runCatching { latch.await(3_000L, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return ref.get()
    }

    private fun clipboardManager() =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    // 打开其他应用（launch intent）；null = 成功，非 null = 可读错误
    fun launchApp(packageName: String): String? {
        val intent = appContext.packageManager.getLaunchIntentForPackage(packageName)
            ?: return "未找到应用「$packageName」：包名不对或未安装"
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            null
        } catch (e: Exception) {
            "打开「$packageName」失败：${e.message ?: "系统拒绝"}"
        }
    }

    // 手势派发：dispatchGesture + 挂起等回调（完成 = true / 取消或派发失败 = false）
    private suspend fun gesture(build: (GestureDescription.Builder) -> Unit): Boolean {
        val svc = service ?: return false
        val builder = GestureDescription.Builder()
        build(builder)
        return suspendCancellableCoroutine { cont ->
            val dispatched = svc.dispatchGesture(
                builder.build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!dispatched && cont.isActive) cont.resume(false)
        }
    }

    // 通知/Toast 缓冲条目（timestamp = AccessibilityEvent.eventTime；type = notification|toast）
    data class NotifiedText(
        val packageName: String,
        val text: String,
        val timestamp: Long,
        val type: String,
    )

    companion object {
        // 服务未启用的统一引导文案（工具层加 ❌ 前缀）
        const val SERVICE_DISABLED_HINT =
            "无障碍服务未启用：请到 本地工具 → Mobile use 工具 → 右上角设置 → 去启用"
        private const val EVENT_BUFFER = 64
        private const val NOTIFICATION_CAP = 20
        private const val TAP_MOVE_PX = 1
        private const val TAP_DURATION_MS = 60L
        private const val LONG_PRESS_MIN_MS = 200L
        private const val LONG_PRESS_MAX_MS = 3_000L
        private const val SWIPE_DURATION_MS = 300L
        private const val MIN_SWIPE_RATIO = 0.05f
    }
}
