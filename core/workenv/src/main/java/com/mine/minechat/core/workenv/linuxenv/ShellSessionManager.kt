package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

// 会话管理器：per-key Mutex（同工作区串行）+ 闲置 TTL 5min 惰性收割 + 污染处置
//（杀会话 → 当条转单发 → 下条重建）；连坏 3 次冷却 10min 直接单发。argv/单发执行以回调注入。
internal class ShellSessionManager(
    // 时钟缝（JVM 单测拨表验 TTL/冷却；真机 = 系统钟）
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val sessions = ConcurrentHashMap<String, CommandSession>()
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val lastUsedAt = ConcurrentHashMap<String, Long>()
    private val strikes = ConcurrentHashMap<String, Int>()
    private val cooldownUntil = ConcurrentHashMap<String, Long>()

    // 执行一条命令：会话优先、坏则降级；结果 mode 尾注 session|oneshot。
    // oneShot 为 suspend：单发叶子包 runInterruptible（协程取消 → 线程中断 → OneShotRunner 杀进程上抛）。
    suspend fun execute(
        sessionKey: String,
        command: String,
        timeoutMs: Long,
        sessionBuilder: () -> CommandSession?,
        oneShot: suspend (String, Long) -> ShellResult,
    ): ShellResult = mutexFor(sessionKey).withLock {
        reapIfIdle(sessionKey)
        if (inCooldown(sessionKey)) return@withLock oneShot(command, timeoutMs)

        var session = sessions[sessionKey]
        if (session != null && !session.alive) {
            killAndDrop(sessionKey, session)
            session = null
        }
        if (session == null) {
            session = tryBuild(sessionBuilder)
            if (session != null) sessions[sessionKey] = session
        }
        if (session == null) return@withLock oneShot(command, timeoutMs)

        val started = now()
        // 会话叶子包 runInterruptible：取消 → 线程中断 → poll 抛 InterruptedException → 收敛为
        // CancellationException 落进下方杀会话分支——绝不走「污染降级」（取消时降级重跑 = 写命令双执行）。
        val outcome = try {
            runInterruptible { session.execute(command, timeoutMs) }
        } catch (e: CancellationException) {
            killAndDrop(sessionKey, session)
            throw e
        } catch (e: Exception) {
            SessionOutcome(-1, "", false, false, polluted = true)
        }
        lastUsedAt[sessionKey] = now()
        if (!outcome.polluted) {
            strikes[sessionKey] = 0
            return@withLock ShellResult(
                exit = outcome.exit,
                output = outcome.output,
                truncated = outcome.truncated,
                timedOut = outcome.timedOut,
                elapsedMs = now() - started,
                mode = ShellExecutor.MODE_SESSION,
            )
        }
        killAndDrop(sessionKey, session)
        degrade(sessionKey, command, timeoutMs, oneShot)
    }

    // 收割全部常驻会话（app 退后台/引擎销毁用；幂等）
    fun shutdown() {
        sessions.values.forEach { runCatching { it.kill() } }
        sessions.clear()
        lastUsedAt.clear()
    }

    // ---- 内部 ----

    private fun mutexFor(sessionKey: String): Mutex = mutexes.computeIfAbsent(sessionKey) { Mutex() }

    private fun tryBuild(builder: () -> CommandSession?): CommandSession? = try {
        builder()?.takeIf { it.alive }
    } catch (e: Exception) {
        null
    }

    // 污染降级：计一次连坏（满 3 次进冷却期），当条改单发跑完
    private suspend fun degrade(
        sessionKey: String,
        command: String,
        timeoutMs: Long,
        oneShot: suspend (String, Long) -> ShellResult,
    ): ShellResult {
        val count = (strikes[sessionKey] ?: 0) + 1
        strikes[sessionKey] = count
        if (count >= STRIKE_LIMIT) cooldownUntil[sessionKey] = now() + COOLDOWN_MS
        return oneShot(command, timeoutMs)
    }

    private fun inCooldown(sessionKey: String): Boolean {
        val until = cooldownUntil[sessionKey] ?: return false
        if (now() < until) return true
        // 冷却届满：清计数，下一条重新给会话机会
        cooldownUntil.remove(sessionKey)
        strikes[sessionKey] = 0
        return false
    }

    private fun reapIfIdle(sessionKey: String) {
        val session = sessions[sessionKey] ?: return
        val last = lastUsedAt[sessionKey] ?: 0L
        if (now() - last > IDLE_TTL_MS) killAndDrop(sessionKey, session)
    }

    private fun killAndDrop(sessionKey: String, session: CommandSession) {
        runCatching { session.kill() }
        sessions.remove(sessionKey, session)
        lastUsedAt.remove(sessionKey)
    }

    private companion object {
        const val IDLE_TTL_MS = 5 * 60_000L
        const val STRIKE_LIMIT = 3
        const val COOLDOWN_MS = 10 * 60_000L
    }
}
