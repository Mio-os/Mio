package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 唤醒源：同一条 run 链路上「谁让它跑的」；MessageSource 的枚举镜像源（name.lowercase() 即落库字面量）。
// MEMORY 仅用于读取旧运行记录和协议值。
@Serializable
enum class RunSource { USER, SCHEDULE, JOB, SUBAGENT, EXTERNAL, GOAL, MEMORY }