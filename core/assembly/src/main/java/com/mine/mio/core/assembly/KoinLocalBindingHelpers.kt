package com.mine.mio.core.assembly

import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope

/**
 * 本机后端限定符：Android 客户端将内核与仓储实现锁定在本机，防止切到远端节点后出现内部回环串台。
 */
val LOCAL_BACKEND_QUALIFIER: Qualifier = named("local_backend")

/**
 * 将已注册的具体实现同时投影到「本机限定符 + 默认未限定」两个槽位，消除手工重复写两遍 `single<I>` 的胶水。
 */
internal inline fun <reified I : Any, reified Impl : I> Module.bindDual(
    localQualifier: Qualifier = LOCAL_BACKEND_QUALIFIER,
) {
    single<I>(localQualifier) { get<Impl>() }
    single<I> { get<Impl>() }
}

/**
 * 在装配模块中读取本机仓（[localQualifier] 为空时直接走默认绑定）。
 */
internal inline fun <reified T : Any> Scope.local(localQualifier: Qualifier?): T = get(localQualifier)
