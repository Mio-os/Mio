package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.tools.component.AgentToolsSection
import com.mine.minechat.feature.tools.component.ImageToolsSection
import com.mine.minechat.feature.tools.component.MemoryToolsSection
import com.mine.minechat.feature.tools.component.MobileToolsSection
import com.mine.minechat.feature.tools.component.SkillToolsSection
import com.mine.minechat.feature.tools.component.WorkEnvToolsSection

// 任务工具配置体（自动化任务「工具」页正文；app 薄壳 slot 注入给 feature:automation——禁止 feature 互依赖）。
// 与会话·本地工具（SessionLocalToolsBody）同一套七分区组件、同一份文案；差异只有两点：
// ① 数据面 = 任务 toolGroups（合成 config，开关经 onToggleTool 回传给任务）；
// ② 三个资源绑定行不渲染（任务无知识库/工作环境/生图模型存储位——跟锚走）。
@Composable
fun TaskToolsBody(
    localTools: List<String>,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val config = SessionConfig(localTools = localTools)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        LocalToolsContent(config = config, onToggleTool = onToggleTool)
        KnowledgeToolsContent(
            config = config,
            knowledgeBases = emptyList(),
            onToggleTool = onToggleTool,
            onBindKnowledgeClick = null,
        )
        WorkEnvToolsSection(
            config = config,
            workEnvs = emptyList(),
            onToggleTool = onToggleTool,
            onBindWorkEnvClick = null,
        )
        ImageToolsSection(
            config = config,
            imageModels = emptyList(),
            onToggleTool = onToggleTool,
            onBindImageModelClick = null,
        )
        MemoryToolsSection(config = config, onToggleTool = onToggleTool)
        SkillToolsSection(config = config, onToggleTool = onToggleTool)
        AgentToolsSection(config = config, onToggleTool = onToggleTool)
        MobileToolsSection(config = config, onToggleTool = onToggleTool)
    }
}