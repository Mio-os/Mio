package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 光标跟随输入框——**全项目多行输入的标准公共组件**（原 feature/assistant 私有，
 * 预设/正则/世界书编辑器接入后按两次法则上提至此）。使用方：助手系统提示页 /
 * 角色卡 CardField 多行分支 / [EditorTextField] 多行分支（预设条目·正则·世界书共用）/
 * 预设「模板」页签字段 / 工具描述页（本地工具详情 + MCP 工具清单，3~6 行）。
 *
 * 基于新式 TextFieldState API（老 String value 版不暴露框内 ScrollState，接不了跟随逻辑）：
 *  - 框高在 [minLines]~[maxLines] 行间随内容生长（min=max 即固定高度），到顶后超出部分全在框内部滚；
 *  - **双向光标跟随**：光标行低于框内可视底 → 下滚追随；高于可视顶 → 上滚拉回
 *    （初版只下不上，配合「首帧滚到底」补丁造成回拉失效，已修复）；
 *  - **外层顶起协同**：本框持焦且键盘弹出/高度变化时，向外层可滚祖先（verticalScroll /
 *    LazyColumn 均认 bringIntoView 协议）发滚入可视区请求，把框顶到键盘上方——双滚动
 *    宿主（SettingsPage 系页面）由此恢复「页面顶框」；无外层滚动的宿主（系统提示页
 *    imePadding 压缩盒）请求自动 no-op。组件对宿主滚动结构无感，不再要求页面单滚动化。
 *
 * 几何取值：当前 foundation 的 TextFieldState 未暴露真实排版结果，光标行位置用
 * TextMeasurer 按框内默认字号（bodyLarge）与文本区宽度离屏重测；上滚分支只比较
 * 「行顶 vs 框内滚动偏移」（顶部内边距估值两侧抵消 = 精确触发），下滚分支的
 * 顶部内边距估值 [Dimens.cursorFieldTextTopInset] 与重测误差由
 * [Dimens.cursorFieldBottomMargin] 安全边距兜底。
 *
 * [label] 为 null 时不渲染浮动 label（预设模板页签等标题外置的场景）；[labelStyle] 为空时
 * 走 M3 默认 label 排版（角色卡 CardField 传 bodySmall 保持原视觉）；编辑器场景
 * [colors] 传 editorFieldColors()（透明底+描边），助手页留 M3 默认。
 * [textStyle] 供等宽字体等场景覆盖正文排版（光标跟随的离屏重测同用此样式，几何保持一致）。
 *
 * 2026-09-26 ④ B批拆包：主件只留状态装配 + OutlinedTextField；三组效应拆 [CursorFieldTextSync]
 * （归零/回灌/上报防环，lastSynced 随迁）、[CursorFieldImeLift]（持焦外层顶起）、
 * [CursorFieldFollow]（双向光标跟随 + 离屏重测）；fieldBounds 改 State 对象下传（效应内活读），
 * 子件调用顺序保持原效应启动顺序，行为零变。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CursorFollowTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier,
    minLines: Int = 3,
    maxLines: Int = 10,
    shape: Shape = RoundedCornerShape(Dimens.cursorFieldCorner),
    placeholder: String? = null,
    labelStyle: TextStyle? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    // 默认 = 编辑器统一配色（M3 出厂同款：失焦描边 outline 槽；2026-10-21 归一——
    // 旧默认裸出厂曾与 editorFieldColors 两档口径并存，直调点失焦描边深浅不一）
    colors: TextFieldColors = editorFieldColors(),
    readOnly: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val state = rememberTextFieldState(value)
    val fieldScroll = rememberScrollState()
    val bringer = remember { BringIntoViewRequester() }
    val fieldBoundsState = remember { mutableStateOf<Rect?>(null) }
    var hasFocus by remember { mutableStateOf(false) }

    CursorFieldTextSync(state = state, value = value, hasFocus = hasFocus, onValueChange = onValueChange)
    CursorFieldImeLift(hasFocus = hasFocus, bringer = bringer)
    CursorFieldFollow(
        state = state,
        fieldScroll = fieldScroll,
        fieldBoundsState = fieldBoundsState,
        textStyle = textStyle,
    )

    OutlinedTextField(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { fieldBoundsState.value = it.boundsInRoot() }
            .onFocusChanged { hasFocus = it.isFocused }
            .bringIntoViewRequester(bringer),
        readOnly = readOnly,
        label = label?.let { l -> { if (labelStyle != null) Text(l, style = labelStyle) else Text(l) } },
        placeholder = placeholder?.let { { Text(it) } },
        shape = shape,
        textStyle = textStyle,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines),
        colors = colors,
        scrollState = fieldScroll,
    )
}

/**
 * 文本双向同步（2026-09-26 ④ B批拆包自 [CursorFollowTextField]，注释与逻辑逐字平移）：
 * 归零 / 外部值回灌 / 输入上报三效应；防环变量 lastSynced 随唯一消费方迁入。
 * [hasFocus] 值参安全：回灌效应以 value 为键，value 变化重组时捕获的必是当帧焦点态。
 */
@Composable
private fun CursorFieldTextSync(
    state: TextFieldState,
    value: String,
    hasFocus: Boolean,
    onValueChange: (String) -> Unit,
) {
    // 上报/回灌防环：记录最后一次双方同步过的文本
    var lastSynced by remember { mutableStateOf(value) }

    // 首次进入把光标置开头：rememberTextFieldState 默认把构造文本的光标停在**末尾**，
    // 跟随逻辑会在首帧把「光标所在的最后一行」滚进可见区 → 进页面未经操作就停在底部。
    // 归零后打开页面稳定展示文本顶部；后续点选/打字跟随不受影响。
    LaunchedEffect(Unit) {
        state.edit { selection = TextRange.Zero }
    }

    // 外部值变化（即时 upsert 回灌 / 整卡导入覆盖）时同步进 state；打字回显（值相同）不动作。
    // 回灌后光标：持焦中停在文末（连续输入的自然位置，不再跳回开头），未持焦归零（防跟随滚到底部）。
    LaunchedEffect(value) {
        if (value != state.text.toString()) {
            lastSynced = value
            state.edit {
                replace(0, length, value)
                // TextFieldBuffer.selection 是 var 属性（1.12.0），赋值而非 setSelection()
                selection = if (hasFocus) TextRange(value.length) else TextRange.Zero
            }
        }
    }

    // 输入上报：state.text 变化 → 回调外部（打字/删除/粘贴都走这里）
    LaunchedEffect(Unit) {
        snapshotFlow { state.text.toString() }
            .collect { t -> if (t != lastSynced) { lastSynced = t; onValueChange(t) } }
    }
}

/** 持焦外层顶起（2026-09-26 ④ B批拆包自 [CursorFollowTextField]）：监听键盘 inset 逐次重发滚入可视区请求。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CursorFieldImeLift(hasFocus: Boolean, bringer: BringIntoViewRequester) {
    val density = LocalDensity.current
    // WindowInsets.ime 是 @Composable getter：组合期先取实例，inset 值本身是快照态，snapshotFlow 内读取即被追踪
    val imeInsets = WindowInsets.ime

    // 外层顶起：持焦期间监听键盘 inset（弹出/高度调整逐帧发射），每次变化都向外层可滚
    // 祖先重发滚入可视区请求——键盘动画压缩视口后由最后一次请求按最终几何补滚，
    // 修掉「原生 bringIntoView 只在聚焦瞬间发一次、视口缩小后无人再管」的顶起失效。
    LaunchedEffect(hasFocus) {
        if (!hasFocus) return@LaunchedEffect
        snapshotFlow { imeInsets.getBottom(density) }
            .collect { imeBottom -> if (imeBottom > 0) bringer.bringIntoView() }
    }
}

/**
 * 双向光标跟随（2026-09-26 ④ B批拆包自 [CursorFollowTextField]，几何逻辑逐字平移）：
 * 离屏重测 + 选区变化 / 内容生长两条跟随效应；[fieldBoundsState] 以 State 对象下传，
 * 效应内活读（值参捕获会冻结首帧几何 = 行为改变，禁止）。
 */
@Composable
private fun CursorFieldFollow(
    state: TextFieldState,
    fieldScroll: ScrollState,
    fieldBoundsState: State<Rect?>,
    textStyle: TextStyle,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer()
    val topInsetPx = with(density) { Dimens.cursorFieldTextTopInset.toPx() }
    val hPaddingPx = with(density) { Dimens.cursorFieldTextHPadding.toPx() }
    val marginPx = with(density) { Dimens.cursorFieldBottomMargin.toPx() }

    /** 把光标行滚进框内可见区（双向）；框未布局时不动。 */
    fun followCursor() {
        val bounds = fieldBoundsState.value ?: return
        // TextFieldState 在当前 foundation 版本未暴露真实排版，按文本区宽度用框内默认字号离屏重测
        val textWidthPx = (bounds.width - hPaddingPx * 2).coerceAtLeast(1f).roundToInt()
        val layout = textMeasurer.measure(
            text = AnnotatedString(state.text.toString()),
            style = textStyle,
            constraints = Constraints(maxWidth = textWidthPx),
        )
        val offset = state.selection.max.coerceIn(0, state.text.length)
        val line = layout.getLineForOffset(offset)
        val lineTop = layout.getLineTop(line)
        val lineBottom = layout.getLineBottom(line)
        // 行在框内视口的 y（顶部内边距估值 + 排版坐标 − 框内滚动偏移）
        val yTop = topInsetPx + lineTop - fieldScroll.value
        val yBottom = topInsetPx + lineBottom - fieldScroll.value
        val visibleBottom = bounds.height - marginPx
        when {
            // 下滚：行底超出可视底（打字/下移主路径），超出多少滚多少
            yBottom > visibleBottom ->
                scope.launch { fieldScroll.scrollBy(yBottom - visibleBottom) }
            // 上滚：行顶高过滚动窗口顶（lineTop < value，估值两边抵消 = 精确）。
            // 仅当该行放得进可视文本区才回拉，防「行高 > 压缩后框高」时与下滚分支互相打架振荡
            lineTop < fieldScroll.value &&
                (yBottom - yTop) <= (visibleBottom - topInsetPx) ->
                scope.launch { fieldScroll.scrollBy(yTop - topInsetPx) }
        }
    }

    // 点选 / 输入（选区变化）→ 跟随
    LaunchedEffect(Unit) {
        snapshotFlow { state.selection }.collect { followCursor() }
    }

    // 内容生长到限高 / 键盘弹出收起压缩框高（maxValue 与框高随内容/约束变化）→ 跟随
    LaunchedEffect(Unit) {
        snapshotFlow { fieldScroll.maxValue to fieldBoundsState.value?.height }.collect { followCursor() }
    }
}

@Preview(showBackground = true)
@Composable
private fun CursorFollowTextFieldPreview() {
    MineChatTheme {
        CursorFollowTextField(
            value = "你是一个乐于助人的助手。",
            onValueChange = {},
            label = "系统提示词",
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 10,
        )
    }
}
