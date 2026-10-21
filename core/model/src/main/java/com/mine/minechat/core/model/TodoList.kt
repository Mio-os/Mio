package com.mine.minechat.core.model

/** 任务清单条目状态（T2 任务清单：会话级内存态，零持久化）。 */
enum class TodoStatus { PENDING, IN_PROGRESS, COMPLETED }

/** 任务清单条目（模型经 `todo_write` 维护，UI 进度卡渲染；进程死即失）。 */
data class TodoItem(val text: String, val status: TodoStatus = TodoStatus.PENDING)
