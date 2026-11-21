package com.mine.minechat.core.workenv.filecore

// 引擎内部的文件面失败异常：消息即给用户/AI 看的可读中文；
// 工具层 catch 后拼 ❌ 前缀回炉，用户侧仓库 catch 后按契约转 null/false。
class WorkEnvFileException(message: String) : IllegalArgumentException(message)
