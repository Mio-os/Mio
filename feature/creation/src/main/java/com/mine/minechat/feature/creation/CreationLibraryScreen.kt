package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.ImageCreationMode
import com.mine.minechat.core.model.generation.ImageCreationOrigin
import org.koin.androidx.compose.koinViewModel

@Composable
fun CreationLibraryScreen(inset: Dp, open: (String) -> Unit, vm: CreationLibraryViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    CreationLibraryContent(state, inset, open, vm::generate)
}

@Composable
private fun CreationLibraryContent(state: CreationLibraryState, inset: Dp, open: (String) -> Unit,
    generate: (ImageCreationMode, String, String) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(ImageCreationMode.SIMPLE) }
    var simpleId by rememberSaveable { mutableStateOf("") }
    var advancedId by rememberSaveable { mutableStateOf("") }
    var prompt by rememberSaveable { mutableStateOf("") }
    var picker by remember { mutableStateOf(false) }
    val simple = mode == ImageCreationMode.SIMPLE
    val choices = if (simple) state.simple else state.advanced
    val selected = choices.find { it.first == if (simple) simpleId else advancedId }
    LazyColumn(modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentPadding = PaddingValues(start = Dimens.pageSideInset, end = Dimens.pageSideInset, bottom = inset + Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        item { Text("创作库", style = MaterialTheme.typography.headlineMedium) }
        item { Row { ImageCreationMode.entries.forEach { choice -> FilterChip(selected = choice == mode,
            onClick = { mode = choice; picker = false }, label = { Text(if (choice == ImageCreationMode.SIMPLE) "简单生图" else "高级生图") }) } } }
        item { Box {
            TextButton(enabled = choices.isNotEmpty(), onClick = { picker = true }) {
                Text(selected?.second ?: if (simple) "选择通用生图模型" else "选择高级图片配置")
            }
            DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
                choices.forEach { (id, title) -> DropdownMenuItem(text = { Text(title) }, onClick = {
                    if (simple) simpleId = id else advancedId = id
                    picker = false
                }) }
            }
        } }
        if (choices.isEmpty()) item { Text(if (simple) "请先在提供商的通用模型页添加 IMAGE 模型" else "请先在提供商的图片配置页新建配置") }
        item { EditorTextField("画面描述", prompt, { prompt = it }, minLines = 2) }
        item { Button(onClick = { selected?.let { generate(mode, it.first, prompt) } },
            enabled = !state.busy && selected != null && prompt.isNotBlank()) { Text(if (state.busy) "生成中…" else "生成并保存") } }
        if (state.status.isNotBlank()) item { Text(state.status) }
        item { Text("已生成的作品", style = MaterialTheme.typography.titleMedium) }
        items(state.works, key = { it.reference }) { work ->
            val source = requireNotNull(work.creation)
            val origin = if (source.origin == ImageCreationOrigin.LIBRARY) "独立创作" else "工具调用"
            val method = if (source.mode == ImageCreationMode.SIMPLE) "简单" else "高级"
            EntityCard(title = source.prompt.take(64), subtitle = "$origin · $method · ${source.bindingId}", onClick = { open(work.reference) })
        }
    }
}

@Preview
@Composable
private fun CreationPreview() = CreationLibraryContent(CreationLibraryState(), Dimens.spacingL, {}, { _, _, _ -> })
