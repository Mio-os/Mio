package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.db.FlowExecutionDatabase
import com.mine.minechat.core.database.db.FlowExecutionEntity
import com.mine.minechat.core.database.db.FlowExecutionEventEntity
import com.mine.minechat.core.domain.repository.FlowExecutionRepository
import com.mine.minechat.core.domain.session.RunTerminalRepository
import com.mine.minechat.core.model.FlowExecution
import com.mine.minechat.core.model.FlowExecutionStatus
import com.mine.minechat.core.model.FlowTaskExecution
import com.mine.minechat.core.model.FlowNodeProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

class FlowExecutionRepositoryImpl(
    private val db: FlowExecutionDatabase,
    private val terminals: RunTerminalRepository,
) : FlowExecutionRepository {
    private val dao = db.executions()
    private val json = Json { ignoreUnknownKeys = true }
    private val startup = Mutex()
    private var recovered = false

    private suspend fun recover() = startup.withLock {
        if (recovered) return@withLock
        db.withTransaction {
            dao.all().forEach { row ->
                val run = decode(row)
                if (run.status == FlowExecutionStatus.RUNNING) {
                    val status = when (terminals.state(run.id)) {
                        "COMPLETED" -> FlowExecutionStatus.SUCCEEDED
                        "FAILED", "SKIPPED" -> FlowExecutionStatus.FAILED
                        "CANCELLED" -> FlowExecutionStatus.CANCELLED
                        else -> FlowExecutionStatus.INTERRUPTED
                    }
                    write(run.copy(status = status, tasks = run.tasks.map {
                        if (it.status in ACTIVE) it.copy(status = status) else it
                    }), "run/${status.name.lowercase()}")
                }
            }
        }
        recovered = true
    }

    override fun observe(sessionId: String): Flow<List<FlowExecution>> = flow {
        recover()
        emitAll(dao.observe(sessionId).map { rows -> rows.map(::decode) })
    }

    override suspend fun begin(execution: FlowExecution) {
        recover()
        db.withTransaction { write(execution, "run/start") }
    }

    override suspend fun node(runId: String, progress: FlowNodeProgress) {
        db.withTransaction {
            val run = decode(requireNotNull(dao.get(runId)))
            val nodes = if (run.nodes.lastOrNull()?.nodeId == progress.nodeId) {
                run.nodes.dropLast(1) + progress
            } else run.nodes + progress
            write(run.copy(nodes = nodes), "node/${progress.phase.name.lowercase()}",
                json.encodeToString(FlowNodeProgress.serializer(), progress))
        }
    }

    override suspend fun task(runId: String, task: FlowTaskExecution) {
        db.withTransaction {
            val run = decode(requireNotNull(dao.get(runId)))
            val tasks = if (run.tasks.any { it.id == task.id }) {
                run.tasks.map { if (it.id == task.id) task else it }
            } else run.tasks + task
            write(run.copy(tasks = tasks), "task/${task.status.name.lowercase()}", json.encodeToString(FlowTaskExecution.serializer(), task))
        }
    }

    override suspend fun finish(runId: String, status: FlowExecutionStatus, error: String?) {
        db.withTransaction {
            val run = decode(requireNotNull(dao.get(runId)))
            write(run.copy(status = status, error = error, tasks = run.tasks.map {
                if (it.status in ACTIVE) it.copy(status = status, error = error) else it
            }), "run/${status.name.lowercase()}")
        }
    }

    override suspend fun delete(runId: String) {
        db.withTransaction { dao.deleteEvents(runId); dao.delete(runId) }
    }

    private fun decode(row: FlowExecutionEntity) = json.decodeFromString(FlowExecution.serializer(), row.payload)

    private companion object {
        val ACTIVE = setOf(FlowExecutionStatus.QUEUED, FlowExecutionStatus.RUNNING)
    }

    private suspend fun write(run: FlowExecution, type: String, eventPayload: String? = null) {
        val payload = json.encodeToString(FlowExecution.serializer(), run)
        dao.put(FlowExecutionEntity(run.id, run.sessionId, run.startedAt, payload))
        dao.event(FlowExecutionEventEntity(runId = run.id, type = type,
            payload = eventPayload ?: payload, timestamp = System.currentTimeMillis()))
    }
}
