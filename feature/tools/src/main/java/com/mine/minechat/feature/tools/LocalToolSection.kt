package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.minechat.core.domain.tool.BROWSER_TOOL_ID
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.ADVANCED_IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.VIDEO_TOOL_ID
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.JOB_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.READ_IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SESSION_TOOL_ID
import com.mine.minechat.core.domain.tool.SKILL_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
import com.mine.minechat.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID

// 工具集合与各工具配置入口共用的分区和组内顺序。
internal enum class LocalToolSection(val title: Int, vararg val groupIds: String) {
    SEARCH(
        R.string.tools_local_section_search,
        WEB_SEARCH_TOOL_ID,
        VERCEL_GATEWAY_TOOL_ID,
        MOEGIRL_TOOL_ID,
        GOOGLE_TOOL_ID,
        HANIME_TOOL_ID,
        WEBGRAB_TOOL_ID,
    ),
    KNOWLEDGE(R.string.tools_local_section_knowledge, KNOWLEDGE_TOOL_ID),
    WORKENV(R.string.tools_local_section_workenv, WORKENV_TOOL_ID),
    IMAGE(R.string.tools_local_section_image, IMAGE_TOOL_ID, ADVANCED_IMAGE_TOOL_ID, READ_IMAGE_TOOL_ID),
    VIDEO(R.string.tools_local_section_video, VIDEO_TOOL_ID),
    MEMORY(R.string.tools_local_section_memory, MEMORY_TOOL_ID),
    SKILL(R.string.tools_local_section_skill, SKILL_TOOL_ID),
    AGENT(
        R.string.tools_local_section_agent,
        AGENT_TOOL_ID,
        SESSION_TOOL_ID,
        JOB_TOOL_ID,
        INTERACTION_TOOL_ID,
        GOAL_TOOL_ID,
        TODO_TOOL_ID,
        SCHEDULE_TOOL_ID,
        SEARCH_TOOL_ID,
    ),
    AUTO_USE(R.string.tools_local_section_auto_use, MOBILE_TOOL_ID, BROWSER_TOOL_ID),
    APP_CONFIG(R.string.tools_local_section_appconfig, APP_CONFIG_TOOL_ID),
}

// 工具集副标题：组 id → 一行简介；未知组返回 null（行不显副题）。
@Composable
internal fun toolSetSubtitle(id: String): String? = when (id) {
    MOEGIRL_TOOL_ID -> stringResource(R.string.tools_local_group_moegirl_desc)
    WEB_SEARCH_TOOL_ID -> stringResource(R.string.tools_web_search_desc)
    VERCEL_GATEWAY_TOOL_ID -> stringResource(R.string.tools_vercel_desc)
    GOOGLE_TOOL_ID -> stringResource(R.string.tools_local_group_google_desc)
    HANIME_TOOL_ID -> stringResource(R.string.tools_local_group_hanime_desc)
    WEBGRAB_TOOL_ID -> stringResource(R.string.tools_local_group_webgrab_desc)
    BROWSER_TOOL_ID -> stringResource(R.string.tools_local_group_browser_desc)
    KNOWLEDGE_TOOL_ID -> stringResource(R.string.tools_local_group_knowledge_desc)
    WORKENV_TOOL_ID -> stringResource(R.string.tools_local_group_workenv_desc)
    VIDEO_TOOL_ID -> "用绑定的视频配置创建任务或查询进度"
    ADVANCED_IMAGE_TOOL_ID -> "使用独立的图片配置和协议字段，不调用简单模型"
    IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_image_desc)
    READ_IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_read_image_desc)
    MEMORY_TOOL_ID -> stringResource(R.string.tools_local_group_memory_desc)
    AGENT_TOOL_ID -> stringResource(R.string.tools_local_group_agent_desc)
    TODO_TOOL_ID -> stringResource(R.string.tools_local_group_todo_desc)
    SCHEDULE_TOOL_ID -> stringResource(R.string.tools_local_group_schedule_desc)
    GOAL_TOOL_ID -> stringResource(R.string.tools_local_group_goal_desc)
    SESSION_TOOL_ID -> stringResource(R.string.tools_local_group_session_desc)
    INTERACTION_TOOL_ID -> stringResource(R.string.tools_local_group_interaction_desc)
    JOB_TOOL_ID -> stringResource(R.string.tools_local_group_job_desc)
    SEARCH_TOOL_ID -> stringResource(R.string.tools_local_group_search_desc)
    SKILL_TOOL_ID -> stringResource(R.string.tools_local_group_skill_desc)
    MOBILE_TOOL_ID -> stringResource(R.string.tools_local_group_mobile_desc)
    APP_CONFIG_TOOL_ID -> stringResource(R.string.tools_local_group_appconfig_desc)
    else -> null
}

// 工具集显示名：group id → 中文名，未知组兜底回 id。列表页与详情页共用（internal）。
@Composable
internal fun toolSetDisplayName(id: String): String = when (id) {
    MOEGIRL_TOOL_ID -> stringResource(R.string.tools_local_group_moegirl)
    WEB_SEARCH_TOOL_ID -> stringResource(R.string.tools_web_search)
    VERCEL_GATEWAY_TOOL_ID -> stringResource(R.string.tools_vercel_title)
    GOOGLE_TOOL_ID -> stringResource(R.string.tools_local_group_google)
    HANIME_TOOL_ID -> stringResource(R.string.tools_local_group_hanime)
    WEBGRAB_TOOL_ID -> stringResource(R.string.tools_local_group_webgrab)
    BROWSER_TOOL_ID -> stringResource(R.string.tools_local_group_browser)
    KNOWLEDGE_TOOL_ID -> stringResource(R.string.tools_local_group_knowledge)
    WORKENV_TOOL_ID -> stringResource(R.string.tools_local_group_workenv)
    VIDEO_TOOL_ID -> "视频生成工具"
    ADVANCED_IMAGE_TOOL_ID -> "高级生图工具"
    IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_image)
    READ_IMAGE_TOOL_ID -> stringResource(R.string.tools_local_group_read_image)
    MEMORY_TOOL_ID -> stringResource(R.string.tools_local_group_memory)
    AGENT_TOOL_ID -> stringResource(R.string.tools_local_group_agent)
    TODO_TOOL_ID -> stringResource(R.string.tools_local_group_todo)
    SCHEDULE_TOOL_ID -> stringResource(R.string.tools_local_group_schedule)
    GOAL_TOOL_ID -> stringResource(R.string.tools_local_group_goal)
    SESSION_TOOL_ID -> stringResource(R.string.tools_local_group_session)
    INTERACTION_TOOL_ID -> stringResource(R.string.tools_local_group_interaction)
    JOB_TOOL_ID -> stringResource(R.string.tools_local_group_job)
    SEARCH_TOOL_ID -> stringResource(R.string.tools_local_group_search)
    SKILL_TOOL_ID -> stringResource(R.string.tools_local_group_skill)
    MOBILE_TOOL_ID -> stringResource(R.string.tools_local_group_mobile)
    APP_CONFIG_TOOL_ID -> stringResource(R.string.tools_local_group_appconfig)
    else -> id
}
