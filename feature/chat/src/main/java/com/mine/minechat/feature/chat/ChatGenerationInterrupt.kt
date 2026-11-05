package com.mine.minechat.feature.chat

// 非取消中断（断网/IO 失败/服务端断流）且已把已生成内容收尾落库的包装异常：文案层在原因后追加「已保留已生成的内容」。
internal class InterruptedWithPersistedPartial(val original: Throwable) : Exception(original.message, original)
