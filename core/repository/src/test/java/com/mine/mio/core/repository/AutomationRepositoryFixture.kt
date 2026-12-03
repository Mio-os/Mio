package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AgentConfigDao
import com.mine.mio.core.database.dao.AutomationRoundCursorDao
import com.mine.mio.core.database.dao.AutomationRunDao
import com.mine.mio.core.database.dao.AutomationTaskDao
import com.mine.mio.core.database.dao.PresetDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.AutomationRoundCursorEntity
import com.mine.mio.core.database.entity.AutomationRunEntity
import com.mine.mio.core.database.entity.AutomationTaskEntity
import com.mine.mio.core.database.entity.PresetEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AgentConfigScope
import com.mine.mio.core.model.AgentConfigSource
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

internal class AutomationRepositoryFixture {
    val assistant = AgentConfigSource(AgentConfigScope.ASSISTANT, "a1")
    val tasks = mutableMapOf<String, AutomationTaskEntity>()
    val sessions = mutableMapOf<String, SessionEntity>()
    val runRows = mutableListOf<AutomationRunEntity>()
    val roundCursors = mutableMapOf<Pair<String, String>, AutomationRoundCursorEntity>()
    var rejectInsert = false
    var rejectBindingUpsert = false
    val configs = mutableMapOf(
        ("GLOBAL" to "") to AgentConfigEntity("GLOBAL", "",
            overridesJson = """{"chatModelId":"global-model","presetId":"preset","workenvId":"global-workspace"}"""),
        ("ASSISTANT" to "a1") to assistantRow("kb", "rx"),
    )
    private val preset = PresetEntity("preset", "日报预设")
    private var inTransaction = false

    val repo = AutomationRepositoryImpl(
        taskDao = dao<AutomationTaskDao> { method, args ->
            when (method) {
                "observeAll" -> flow { emit(tasks.values.toList()) }
                "getById" -> tasks[args[0] as String]
                "delete" -> {
                    check(inTransaction)
                    val id = args[0] as String
                    if (tasks[id]?.kind == AutomationKind.USER.name) {
                        tasks.remove(id)
                        1
                    } else 0
                }
                "advanceSchedule" -> {
                    check(inTransaction)
                    val id = args[0] as String
                    val current = tasks.getValue(id)
                    if (current.updatedAt != args[1] || current.nextFireAt != args[2]) 0
                    else {
                        tasks[id] = current.copy(nextFireAt = args[3] as Long?, lastRunAt = args[4] as Long?)
                        1
                    }
                }
                "upsert" -> {
                    check(inTransaction)
                    val row = args[0] as AutomationTaskEntity
                    tasks[row.id] = row
                    Unit
                }
                else -> error(method)
            }
        },
        runDao = dao<AutomationRunDao> { method, args ->
            when (method) {
                "insert" -> {
                    check(inTransaction)
                    check(!rejectInsert)
                    runRows.add(args[0] as AutomationRunEntity)
                    runRows.size.toLong()
                }
                "deleteByTask" -> {
                    runRows.removeAll { it.taskId == args[0] as String }
                    Unit
                }
                else -> error(method)
            }
        },
        cursors = dao<AutomationRoundCursorDao> { method, args ->
            check(inTransaction)
            when (method) {
                "claimedUsers" -> roundCursors[args[0] as String to args[1] as String]?.claimedUsers
                "lastClaimed" -> roundCursors[args[0] as String to args[1] as String]?.lastClaimedTurnAt
                "upsert" -> {
                    val row = args[0] as AutomationRoundCursorEntity
                    roundCursors[row.taskId to row.sessionId] = row
                    Unit
                }
                else -> error(method)
            }
        },
        configs = dao<AgentConfigDao> { method, args ->
            when (method) {
                "observe" -> flow { emit(configs[(args[0] as String) to (args[1] as String)]) }
                "observeByScope" -> flow { emit(configs.values.filter { it.scope == args[0] }) }
                "observeAutomationSessionConfigs" -> flow { emit(configs.values.filter { it.scope == "SESSION" }) }
                "get" -> configs[(args[0] as String) to (args[1] as String)]
                "delete" -> {
                    check(inTransaction)
                    configs.remove((args[0] as String) to (args[1] as String))
                    Unit
                }
                "upsert" -> {
                    check(inTransaction)
                    check(!rejectBindingUpsert)
                    val row = args[0] as AgentConfigEntity
                    configs[row.scope to row.ownerId] = row
                    Unit
                }
                else -> error(method)
            }
        },
        presets = dao<PresetDao> { method, args ->
            when (method) {
                "observeAll" -> flowOf(listOf(preset))
                "getById" -> preset.takeIf { it.id == args[0] }
                else -> error(method)
            }
        },
        sessions = dao<SessionDao> { method, args ->
            when (method) {
                "getById" -> {
                    check(inTransaction)
                    sessions[args[0] as String]
                }
                "observeAllMain" -> flow { emit(sessions.values.toList()) }
                "observeById" -> flow { emit(sessions[args[0] as String]) }
                else -> error(method)
            }
        },
        tx = object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R {
                check(!inTransaction)
                inTransaction = true
                val before = tasks.toMap()
                return try {
                    block()
                } catch (error: Throwable) {
                    tasks.clear()
                    tasks.putAll(before)
                    throw error
                } finally {
                    inTransaction = false
                }
            }
        },
    )

    fun assistantRow(knowledge: String, regexGroup: String) = AgentConfigEntity("ASSISTANT", "a1",
        overridesJson = """{"chatModelId":"assistant-model","knowledgeBaseId":"$knowledge","regexGroupIds":["$regexGroup"]}""")
}

private inline fun <reified T> dao(noinline call: (String, Array<Any?>) -> Any? = { method, _ -> error(method) }): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        call(method.name, args ?: emptyArray())
    } as T
