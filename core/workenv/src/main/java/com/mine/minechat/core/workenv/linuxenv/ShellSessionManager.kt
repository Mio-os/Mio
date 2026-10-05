package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 会话管理器（M2-D3 / §3.4）：`Map<envId, CommandSession>` + per-env [Mutex]（跨聊天并发同工作区串行）
 * + 闲置 TTL 5min **惰性收割**（访问即检，无后台线程）+ 污染处置：杀会话 → **当条转单发** → 下条重建；
 * 连坏 3 次 → 冷却 10min 内直接单发（不再赌会话），冷却届满计数清零重新给会话机会。
 * argv 构建与单发执行都以回调注入（[ShellExecutor] 现场给），本类只管生命周期与降级决策。
 */
internal class ShellSessionManager(
    /** 时钟缝（JVM 单测拨表验 TTL/冷却；真机 = 系统钟）。 */
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val sessions = ConcurrentHashMap<String, CommandSession>()
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val lastUsedAt = ConcurrentHashMap<String, Long>()
    private val strikes = ConcurrentHashMap<String, Int>()
    private val cooldownUntil = ConcurrentHashMap<String, Long>()

    /** 执行一条命令：会话优先、坏则降级；结果 mode 尾注 session|oneshot（§3.4）。 */
    suspend fun execute(
        envId: String,
        command: String,
        timeoutMs: Long,
        sessionBuilder: () -> CommandSession?,
        oneShot: (String, Long) -> ShellResult,
    ): ShellResult = mutexFor(envId).withLock {
        reapIfIdle(envId)
        if (inCooldown(envId)) return@withLock oneShot(command, timeoutMs)

        var session = sessions[envId]
        if (session != null && !session.alive) {
            killAndDrop(envId, session)
            session = null
        }
        if (session == null) {
            session = tryBuild(sessionBuilder)
            if (session != null) sessions[envId] = session
        }
        if (session == null) return@withLock oneShot(command, timeoutMs)

        val started = now()
        val outcome = try {
            session.execute(command, timeoutMs)
        } catch (e: CancellationException) {
            killAndDrop(envId, session)
            throw e
        } catch (e: Exception) {
            SessionOutcome(-1, "", false, false, polluted = true)
        }
        lastUsedAt[envId] = now()
        if (!outcome.polluted) {
            strikes[envId] = 0
            return@withLock ShellResult(
                exit = outcome.exit,
                output = outcome.output,
                truncated = outcome.truncated,
                timedOut = outcome.timedOut,
                elapsedMs = now() - started,
                mode = ShellExecutor.MODE_SESSION,
            )
        }
        killAndDrop(envId, session)
        degrade(envId, command, timeoutMs, oneShot)
    }

    /** 收割全部常驻会话（app 退后台/引擎销毁用；幂等）。 */
    fun shutdown() {
        sessions.values.forEach { runCatching { it.kill() } }
        sessions.clear()
        lastUsedAt.clear()
    }

    // ---- 内部 ----

    private fun mutexFor(envId: String): Mutex = mutexes.computeIfAbsent(envId) { Mutex() }

    private fun tryBuild(builder: () -> CommandSession?): CommandSession? = try {
        builder()?.takeIf { it.alive }
    } catch (e: Exception) {
        null
    }

    /** 污染降级：计一次连坏（满 3 次进冷却期），当条改单发跑完。 */
    private fun degrade(
        envId: String,
        command: String,
        timeoutMs: Long,
        oneShot: (String, Long) -> ShellResult,
    ): ShellResult {
        val count = (strikes[envId] ?: 0) + 1
        strikes[envId] = count
        if (count >= STRIKE_LIMIT) cooldownUntil[envId] = now() + COOLDOWN_MS
        return oneShot(command, timeoutMs)
    }

    private fun inCooldown(envId: String): Boolean {
        val until = cooldownUntil[envId] ?: return false
        if (now() < until) return true
        // 冷却届满：清计数，下一条重新给会话机会
        cooldownUntil.remove(envId)
        strikes[envId] = 0
        return false
    }

    private fun reapIfIdle(envId: String) {
        val session = sessions[envId] ?: return
        val last = lastUsedAt[envId] ?: 0L
        if (now() - last > IDLE_TTL_MS) killAndDrop(envId, session)
    }

    private fun killAndDrop(envId: String, session: CommandSession) {
        runCatching { session.kill() }
        sessions.remove(envId, session)
        lastUsedAt.remove(envId)
    }

    private companion object {
        const val IDLE_TTL_MS = 5 * 60_000L
        const val STRIKE_LIMIT = 3
        const val COOLDOWN_MS = 10 * 60_000L
    }
}
