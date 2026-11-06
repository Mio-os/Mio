package com.mine.minechat.core.model

// 唤醒源：同一条 run 链路上「谁让它跑的」；MessageSource 的枚举镜像源（name.lowercase() 即落库字面量）。
enum class RunSource { USER, SCHEDULE, JOB, SUBAGENT, EXTERNAL, GOAL }