package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.GOAL_TOOL_ID
import com.mine.minechat.core.domain.tool.HANIME_TOOL_ID
import com.mine.minechat.core.domain.tool.IMAGE_TOOL_ID
import com.mine.minechat.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.minechat.core.domain.tool.JOB_TOOL_ID
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.SEARCH_TOOL_ID
import com.mine.minechat.core.domain.tool.SESSION_TOOL_ID
import com.mine.minechat.core.domain.tool.TODO_TOOL_ID
import com.mine.minechat.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.minechat.core.domain.tool.WORKENV_TOOL_ID

// 工具集人读标签（组 id → 中文名；未知组兜底回 id；纯函数——常量表无资源依赖）。
// 偏好设置页与工具页共用。
internal fun groupLabel(groupId: String): String = when (groupId) {
    MEMORY_TOOL_ID -> "记忆"
    AGENT_TOOL_ID -> "子代理"
    SCHEDULE_TOOL_ID -> "定时唤醒"
    KNOWLEDGE_TOOL_ID -> "知识检索"
    WORKENV_TOOL_ID -> "工作环境"
    WEBGRAB_TOOL_ID -> "网页抓取"
    MOEGIRL_TOOL_ID -> "萌娘百科"
    HANIME_TOOL_ID -> "Hanime"
    IMAGE_TOOL_ID -> "生图"
    TODO_TOOL_ID -> "任务清单"
    GOAL_TOOL_ID -> "目标"
    SESSION_TOOL_ID -> "会话工具"
    INTERACTION_TOOL_ID -> "交互"
    JOB_TOOL_ID -> "后台作业"
    SEARCH_TOOL_ID -> "工具发现"
    else -> groupId
}
