package com.mine.minechat.core.domain.tool

// 本地工具组 id 常量（feature 层不能依赖工具实现模块，故放 core:domain）。
const val KNOWLEDGE_TOOL_ID = "knowledge"

// 工作环境工具组 id（workenv_* 八件套，实现在 core:workenv）。
const val WORKENV_TOOL_ID = "workenv"

// 图片生成工具组 id（generate_image，实现在 core:tools）。
const val IMAGE_TOOL_ID = "image"

// 记忆工具组 id（memory_read/write/edit/delete 四件，实现在 core:memory）。
const val MEMORY_TOOL_ID = "memory"

// 子代理工具组 id（agent_run，实现在 core:tools）。
const val AGENT_TOOL_ID = "agent"

// 目标工具组 id（goal_set + goal_complete，P5 自主推进）。
const val GOAL_TOOL_ID = "goal"

// 任务清单工具组 id（todo_write，实现在 core:tools）。
const val TODO_TOOL_ID = "todo"

// 定时唤醒工具组 id（schedule_* 四件套，实现在 core:tools）。
const val SCHEDULE_TOOL_ID = "schedule"

// 会话检索工具组 id（session_search，实现在 core:tools）。
const val SESSION_TOOL_ID = "session"

// 交互与交付工具组 id（ask_user_question + present，实现在 core:tools）。
const val INTERACTION_TOOL_ID = "interaction"

// 后台作业工具组 id（job_list，实现在 core:tools）。
const val JOB_TOOL_ID = "job"
