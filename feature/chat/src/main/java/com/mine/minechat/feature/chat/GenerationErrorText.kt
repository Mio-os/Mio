package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.orchestrate.InterruptedWithPersistedPartial
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

// 生成异常 → 用户可读文案（错误分类映射集中处）：网络族异常按类型映射中文可行动提示，原始英文细节归抓包/日志；
// 生成管线自带文案的业务异常原样透传；中断且半截已落库的先解包原因再追加「已保留」后缀。
internal fun generationErrorText(e: Throwable): String = when (e) {
    // 中断但半截已落库：先给原因分类、再明确「内容没丢」——后缀只说「已保留」，中断语义由原因部分承载
    is InterruptedWithPersistedPartial -> "${generationErrorText(e.original)}（已保留已生成的内容）"
    is UnknownHostException -> "无法连接服务器：域名解析失败，请检查网络或基础地址"
    is SocketTimeoutException -> "请求超时：服务器未及时响应，请稍后重试"
    // okhttp 把读/写超时包成 InterruptedIOException("timeout")（停滞看门狗触发走这里）；父类分支须排在子类之后
    is InterruptedIOException -> "请求超时：服务器长时间未返回数据，请稍后重试"
    is ConnectException -> "无法连接服务器：请检查网络或基础地址"
    is SSLException -> "安全连接失败：证书校验未通过"
    is IOException -> "网络请求失败：请检查网络后重试"
    else -> e.message ?: e.javaClass.simpleName
}
