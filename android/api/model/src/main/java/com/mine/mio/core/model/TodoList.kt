package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 任务清单条目状态（按会话落盘持久化）
@Serializable
enum class TodoStatus { PENDING, IN_PROGRESS, COMPLETED, SKIPPED, FAILED }

// 任务优先级（对齐 ZCode TodoWrite：high/medium/low，缺省 MEDIUM）
@Serializable
enum class TodoPriority { HIGH, MEDIUM, LOW }

// 任务清单条目：模型经 todo_write 维护，UI 进度卡渲染，进程死即失
@Serializable
data class TodoItem(
    val text: String,
    val status: TodoStatus = TodoStatus.PENDING,
    val priority: TodoPriority = TodoPriority.MEDIUM,
)
