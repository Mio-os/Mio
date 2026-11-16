package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.PendingKind
import com.mine.minechat.core.kernel.wire.KernelWire
import com.mine.minechat.core.kernel.wire.decodeParts
import com.mine.minechat.core.kernel.wire.encodeParts
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.domain.prompt.pipeline.ChatInputMapper
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.log.MineLog
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

// KernelStore 的文件实现：runs.jsonl + inbox/ + goals/，与事件日志同目录。
// 写走单消费者协程（trySend 非阻塞），失败只记日志；runs 追加写、load 时按 runId 折叠并压紧。
class FileKernelStore(
    private val root: File,
    scope: CoroutineScope,
    // 读写调度（测试注入 test dispatcher；生产默认 IO）。
    private val io: kotlin.coroutines.CoroutineContext = Dispatchers.IO,
) : KernelStore {

    private val runsFile = File(root, "runs.jsonl")
    private val inboxDir = File(root, "inbox")
    private val records = ConcurrentHashMap<RunId, RunRecord>()
    private val inboxes = ConcurrentHashMap<String, List<PendingInput>>()
    private val goals = ConcurrentHashMap<String, com.mine.minechat.core.model.Goal?>()
    private val goalDir = File(root, "goals")
    private val writes = Channel<Write>(Channel.UNLIMITED)

    // 已写入 runs.jsonl 的行数（压紧判据）。
    @Volatile
    private var lines = 0

    init {
        runCatching {
            root.mkdirs()
            inboxDir.mkdirs()
            goalDir.mkdirs()
        }
        scope.launch(io) { drain() }
    }

    override suspend fun load(): KernelSnapshot = withContext(io) {
        loadRuns()
        loadInboxes()
        loadGoals()
        KernelSnapshot(records.values.toList(), inboxes.toMap(), goals.filterValues { it != null }.mapValues { it.value!! })
    }

    override fun saveRun(record: RunRecord) {
        records[record.runId] = record
        writes.trySend(Write.Run(record))
    }

    override fun saveInbox(sessionId: String, items: List<PendingInput>) {
        inboxes[sessionId] = items
        writes.trySend(Write.Inbox(sessionId, items))
    }

    override fun saveGoal(sessionId: String, goal: com.mine.minechat.core.model.Goal?) {
        if (goal == null) goals.remove(sessionId) else goals[sessionId] = goal
        writes.trySend(Write.Goal(sessionId, goal))
    }

    override fun forgetSession(sessionId: String) {
        records.values.removeIf { it.sessionId == sessionId }
        inboxes.remove(sessionId)
        goals.remove(sessionId)
        writes.trySend(Write.Forget(sessionId))
    }

    // ---- 读 ----

    private fun loadRuns() {
        if (!runsFile.isFile) return
        var read = 0
        runsFile.forEachLine { line ->
            read++
            parseRun(line)?.let { records[it.runId] = it }
        }
        lines = read
        // 折叠后仍远小于行数 ⇒ 压紧
        if (read > records.size * 4 + 16) rewriteRuns()
    }

    private fun parseRun(line: String): RunRecord? = runCatching {
        val o = Json.parseToJsonElement(line).jsonObject
        RunRecord(
            runId = RunId(o.str("runId")),
            sessionId = o.str("sessionId"),
            source = enumValueOf(o.str("source")),
            state = enumValueOf(o.str("state")),
            startedAt = o.long("startedAt"),
            turn = o.long("turn").toInt(),
            step = o.long("step").toInt(),
        )
    }.getOrNull()

    private fun loadInboxes() {
        inboxDir.listFiles { f -> f.isFile && f.name.endsWith(".inbox.json") }
            ?.forEach { file ->
                runCatching {
                    val o = Json.parseToJsonElement(file.readText()).jsonObject
                    val sid = o.str("sessionId")
                    val items = o["items"]?.jsonArray?.mapNotNull(::parsePending) ?: emptyList()
                    if (sid.isNotBlank()) inboxes[sid] = items
                }
            }
    }

    private fun parsePending(el: kotlinx.serialization.json.JsonElement): PendingInput? = runCatching {
        val o = el.jsonObject
        val texts = o["texts"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
        val images = o["images"]?.jsonArray?.map { PromptImage(it.jsonPrimitive.content) } ?: emptyList()
        // source 缺席（存量文件）回 USER；坏值不炸整条
        val source = o["source"]?.jsonPrimitive?.contentOrNull
            ?.let { name -> runCatching { com.mine.minechat.core.model.RunSource.valueOf(name) }.getOrNull() }
            ?: com.mine.minechat.core.model.RunSource.USER
        val parts = o["parts"]?.let { KernelWire.decodeParts(it) }
        PendingInput(
            id = o.str("id"),
            kind = enumValueOf(o.str("kind")),
            preview = o.str("preview"),
            message = PromptMessage(
                role = o.str("role"), texts = texts, images = images,
                videos = ChatInputMapper.videosOf(parts.orEmpty()),
            ),
            source = source,
            automationTaskId = o["automationTaskId"]?.jsonPrimitive?.contentOrNull,
            // A2：原始 parts 落盘回读（Document 附件卡等不再退化为 Text+Image 重建）；
            // 缺席（存量文件）= null ⇒ 送达方走现行兜底重建。runId 刻意不落盘（重启另起新号，
            // 避免与恢复态撞车；外部 await 方本就活不过重启）。
            parts = parts,
        )
    }.getOrNull()

    private fun loadGoals() {
        goalDir.listFiles { f -> f.isFile && f.name.endsWith(".goal.json") }
            ?.forEach { file ->
                runCatching {
                    val o = Json.parseToJsonElement(file.readText()).jsonObject
                    val sid = o.str("sessionId")
                    val goal = parseGoal(o) ?: return@runCatching
                    if (sid.isNotBlank()) goals.putIfAbsent(sid, goal)
                }
            }
    }

    private fun parseGoal(o: JsonObject): com.mine.minechat.core.model.Goal? = runCatching {
        com.mine.minechat.core.model.Goal(
            text = o.str("text"),
            status = enumValueOf(o.str("status")),
            turnCount = o.long("turnCount").toInt(),
            maxTurns = o.long("maxTurns").toInt(),
            completedAt = o["completedAt"]?.jsonPrimitive?.longOrNull,
        )
    }.getOrNull()

    // ---- 写 ----

    private suspend fun drain() {
        for (write in writes) {
            runCatching { apply(write) }
                .onFailure { MineLog.w(TAG, "内核持久化写失败（忽略）：${it.message}") }
        }
    }

    private fun apply(write: Write) {
        when (write) {
            is Write.Run -> {
                runsFile.appendText(runToJson(write.record).toString() + "\n")
                lines++
                // 长进程内也要压紧
                if (lines > 512 && lines > records.size * 4) rewriteRuns()
            }
            is Write.Inbox -> atomicWrite(inboxFile(write.sessionId), inboxToJson(write.sessionId, write.items))
            is Write.Goal -> {
                val file = goalFile(write.sessionId)
                if (write.goal == null) runCatching { file.delete() }
                else atomicWrite(file, goalToJson(write.sessionId, write.goal))
            }
            is Write.Forget -> {
                rewriteRuns()
                runCatching { inboxFile(write.sessionId).delete() }
                runCatching { goalFile(write.sessionId).delete() }
            }
        }
    }

    private fun rewriteRuns() {
        val text = buildString {
            records.values.forEach { append(runToJson(it).toString()).append('\n') }
        }
        atomicWrite(runsFile, text)
        lines = records.size
    }

    private fun atomicWrite(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        runCatching {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.onFailure {
            // Windows 上偶发占用：退化为直接写
            target.writeText(text)
            tmp.delete()
        }
    }

    private fun inboxFile(sessionId: String): File {
        val safe = sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        return File(inboxDir, "$safe.inbox.json")
    }

    private fun goalFile(sessionId: String): File {
        val safe = sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        return File(goalDir, "$safe.goal.json")
    }

    // ---- JSON ----

    private fun runToJson(r: RunRecord): JsonObject = buildJsonObject {
        put("runId", JsonPrimitive(r.runId.value))
        put("sessionId", JsonPrimitive(r.sessionId))
        put("source", JsonPrimitive(r.source.name))
        put("state", JsonPrimitive(r.state.name))
        put("startedAt", JsonPrimitive(r.startedAt))
        put("turn", JsonPrimitive(r.turn))
        put("step", JsonPrimitive(r.step))
    }

    private fun inboxToJson(sessionId: String, items: List<PendingInput>): String = buildJsonObject {
        put("sessionId", JsonPrimitive(sessionId))
        put("items", buildJsonArray {
            items.forEach { item ->
                add(buildJsonObject {
                    put("id", JsonPrimitive(item.id))
                    put("kind", JsonPrimitive(item.kind.name))
                    put("preview", JsonPrimitive(item.preview))
                    put("role", JsonPrimitive(item.message.role))
                    put("texts", JsonArray(item.message.texts.map { JsonPrimitive(it) }))
                    put("images", JsonArray(item.message.images.map { JsonPrimitive(it.url) }))
                    put("source", JsonPrimitive(item.source.name))
                    item.automationTaskId?.let { put("automationTaskId", JsonPrimitive(it)) }
                    // A2：原始 parts 全量落盘（八型编解码复用 KernelWireParts）——重启恢复后
                    // Document 附件卡原样回读，不再退化为 Text+Image；null（无 parts）不写字段，
                    // 回读侧缺席 = null 走兜底重建。
                    item.parts?.let { put("parts", KernelWire.encodeParts(it)) }
                })
            }
        })
    }.toString()

    private fun goalToJson(sessionId: String, goal: com.mine.minechat.core.model.Goal): String = buildJsonObject {
        put("sessionId", JsonPrimitive(sessionId))
        put("text", JsonPrimitive(goal.text))
        put("status", JsonPrimitive(goal.status.name))
        put("turnCount", JsonPrimitive(goal.turnCount))
        put("maxTurns", JsonPrimitive(goal.maxTurns))
        goal.completedAt?.let { put("completedAt", JsonPrimitive(it)) }
    }.toString()

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.long(key: String): Long = getValue(key).jsonPrimitive.longOrNull ?: 0L

    private sealed interface Write {
        data class Run(val record: RunRecord) : Write
        data class Inbox(val sessionId: String, val items: List<PendingInput>) : Write
        data class Goal(val sessionId: String, val goal: com.mine.minechat.core.model.Goal?) : Write
        data class Forget(val sessionId: String) : Write
    }

    private companion object {
        const val TAG = "MineChat"
    }
}
