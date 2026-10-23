package com.mine.minechat.feature.netcapture.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.netcapture.NetcaptureDimens
import com.mine.minechat.feature.netcapture.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// ── JSON 树单文件私有常量/尺寸（§7.7 文件顶部集中）──
/** 字符串全文弹层内边距。 */
private val JsonFullTextPadding = 16.dp
/** 全文弹层最多铺多少字符（超长值分段显示，防「整串进一个 Text」）。 */
private const val JsonFullTextChunkChars = 8_000
/** 预取提前量：末尾装载行进入「视口下方一屏」内即自动装下一批。 */
private const val JsonPrefetchScreens = 1.5f

/**
 * JSON 折叠树：递归 Composable 渲染（箭头展开收起 + depth 缩进 + 类型着色），零第三方依赖。
 * 机制参考 MR JsonTree，四处工程化改造：
 * - 箭头复用 AppIcons.Chevron_Right rotate(90°)（§7.6 不新增图标，与抽屉助手切换器同款手法）；
 * - 语法色走主题色槽 / extendColors 语义档（见 JsonLeafNodes.kt），明暗主题自动切换；
 * - 容器子项**分页装载**（[JsonPaging]，口径照抄消息分页：50 项 / 10 万字符取先到、末行一屏内预取）；
 * - 收起的子树不参与组合（AnimatedVisibility），配合 initialExpandLevel 控制首帧组合成本。
 *
 * [stateKey] = 本篇内容的身份（调用方传 body 的指纹）：换一条请求体时批游标与展开态随之重置，
 * 不会把上一条的「已装 5 页」带到下一条上。
 */
@Composable
internal fun JsonTree(
    json: JsonElement,
    modifier: Modifier = Modifier,
    initialExpandLevel: Int = 1,
    stateKey: String = "",
) {
    // 非 null = 弹某条字符串值的全文弹层（聊天请求体的消息文本可达数千字，树上一行放不下）
    var fullText by remember { mutableStateOf<String?>(null) }

    key(stateKey) {
        Column(modifier = modifier.horizontalScroll(rememberScrollState())) {
            JsonNode(
                element = json,
                key = null,
                depth = 0,
                path = "root",
                initialExpandLevel = initialExpandLevel,
                onStringClick = { fullText = it },
            )
        }
    }

    fullText?.let { content ->
        ModalBottomSheet(
            onDismissRequest = { fullText = null },
            // 与详情弹层同款两档状态：Hidden/Expanded（alpha28 ≙ skipPartiallyExpanded=true）
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(JsonFullTextPadding),
            ) {
                // 分段铺：超长值按 JsonFullTextChunkChars 切块（每块一个 Text），避免整串一次排版
                for (start in content.indices step JsonFullTextChunkChars) {
                    val end = minOf(content.length, start + JsonFullTextChunkChars)
                    Text(
                        text = content.substring(start, end),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/** 递归分发：容器节点把子项摊平成 (key/索引 → 元素) 序列共用一个渲染，叶子节点直接渲染。 */
@Composable
private fun JsonNode(
    element: JsonElement,
    key: String?,
    depth: Int,
    path: String,
    initialExpandLevel: Int,
    onStringClick: (String) -> Unit,
) {
    when (element) {
        is JsonObject -> {
            val children = remember(element) { element.entries.map { (k, v) -> k to v } }
            JsonContainerNode(children, "{", "}", key, depth, path, initialExpandLevel, onStringClick)
        }
        is JsonArray -> {
            val children = remember(element) { element.mapIndexed { i, e -> i.toString() to e } }
            JsonContainerNode(children, "[", "]", key, depth, path, initialExpandLevel, onStringClick)
        }
        is JsonPrimitive -> JsonPrimitiveNode(element, key, depth, onStringClick)
        is JsonNull -> JsonNullNode(key, depth)
    }
}

/**
 * 容器节点（对象/数组通用）：箭头 + key + 开括号一行（收起时显示 `{ ... } (N)` 计数摘要），
 * 展开时按页装载子项 + 缩进对齐的闭括号行。
 */
@Composable
private fun JsonContainerNode(
    children: List<Pair<String, JsonElement>>,
    openBracket: String,
    closeBracket: String,
    key: String?,
    depth: Int,
    path: String,
    initialExpandLevel: Int,
    onStringClick: (String) -> Unit,
) {
    // 前 initialExpandLevel 层默认展开、更深层默认收起；saveable 跨配置变化保留手动开合
    var expanded by rememberSaveable { mutableStateOf(depth < initialExpandLevel) }
    // 批游标：本容器已装几页（按 path 隔离——展开 tools 不得搅乱 messages 的游标）
    var pages by rememberSaveable(path) { mutableIntStateOf(1) }
    val indent = NetcaptureDimens.jsonDepthIndent * depth

    Column {
        Row(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = NetcaptureDimens.jsonNodeVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Chevron_Right,
                contentDescription = null,
                modifier = Modifier
                    .padding(start = indent)
                    .size(NetcaptureDimens.jsonArrowSize)
                    .rotate(if (expanded) 90f else 0f),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (key != null) {
                JsonKeyText(key)
                JsonPunctuation(": ")
            }
            JsonPunctuation(if (expanded) openBracket else "$openBracket ... $closeBracket (${children.size})")
        }
        // 收起时子树整体不参与组合——大 body 只铺展开的部分
        AnimatedVisibility(visible = expanded, enter = expandVertically(), exit = shrinkVertically()) {
            Column {
                val end = visibleEnd(children, pages)
                children.subList(0, end).forEachIndexed { index, (childKey, child) ->
                    JsonNode(child, childKey, depth + 1, "$path/$index", initialExpandLevel, onStringClick)
                }
                if (end < children.size) {
                    LoadMoreRow(
                        remaining = children.size - end,
                        indent = indent,
                        onLoad = { pages += 1 },
                    )
                }
                Row(modifier = Modifier.padding(start = indent + NetcaptureDimens.jsonArrowSize)) {
                    JsonPunctuation(closeBracket)
                }
            }
        }
    }
}

/**
 * 「还有 N 项」装载行：点击 = 手动装下一批；出现在视口下方一屏以内 = 自动装（预取，只追加不重建）。
 * 预取阈值取」一屏半「而不是」入屏「——让装载发生在用户真看到装载行之前，翻下去不空档。
 */
@Composable
private fun LoadMoreRow(remaining: Int, indent: Dp, onLoad: () -> Unit) {
    val viewHeight = LocalView.current.height
    // remaining 变化 = 已装新一批 ⇒ 重置预取闸（否则装完第一批后永久不再自动预取）
    var prefetched by remember(remaining) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .onGloballyPositioned { coords ->
                if (!prefetched && viewHeight > 0 &&
                    coords.boundsInWindow().bottom < viewHeight * JsonPrefetchScreens
                ) {
                    prefetched = true
                    onLoad()
                }
            }
            .clickable { onLoad() }
            .padding(
                start = indent + NetcaptureDimens.jsonArrowSize,
                top = NetcaptureDimens.jsonNodeVerticalPadding,
                bottom = NetcaptureDimens.jsonNodeVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.netcapture_body_more, remaining),
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun JsonTreePreview() {
    MineChatTheme {
        JsonTree(
            json = Json.parseToJsonElement(
                """{"model":"deepseek-chat","stream":true,"temperature":0.8,
                   "messages":[{"role":"system","content":"你是助手"},{"role":"user","content":"你好"}],
                   "tools":null}""",
            ),
            initialExpandLevel = 2,
            modifier = Modifier.padding(16.dp),
        )
    }
}
