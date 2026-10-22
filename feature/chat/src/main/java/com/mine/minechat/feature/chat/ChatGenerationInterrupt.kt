package com.mine.minechat.feature.chat

/**
 * 非取消中断（断网 / IO 失败 / 服务端断流）且已把已生成内容收尾落库：包装原始异常交文案层
 * （[generationErrorText]）在原因提示后追加「已保留已生成的内容」——用户在报错当下就知道内容没丢。
 * 用户主动停止（CancellationException）不走这里：那条路径静默、无提示。
 */
internal class InterruptedWithPersistedPartial(val original: Throwable) : Exception(original.message, original)
