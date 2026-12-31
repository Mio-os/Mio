package com.mine.mio.core.domain.command

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

// 进程级统一斜杠命令注册表（纯 JVM，供手机输入框、桌面 CLI、远端节点与 TurnBefore 拦截器共用）：
// 优先级严格按 BUILTIN > PLUGIN > SKILL，支持线程安全热插拔与动态提供者。
class SlashCommandRegistry {
    private val seq = AtomicLong(0L)
    private val entries = CopyOnWriteArrayList<Entry>()
    private val providers = CopyOnWriteArrayList<DynamicSlashCommandProvider>()

    private data class Entry(
        val token: Long,
        val command: SlashCommand,
    )

    fun register(command: SlashCommand): SlashCommandRegistration {
        val normalized = normalizeName(command.name)
            ?: throw IllegalArgumentException("非法斜杠命令名：${command.name}")
        val clean = command.copy(name = normalized)
        val entry = Entry(seq.incrementAndGet(), clean)
        entries.removeIf {
            it.command.name == normalized &&
                it.command.source == clean.source &&
                it.command.ownerId == clean.ownerId
        }
        entries.add(entry)
        return SlashCommandRegistration { entries.remove(entry) }
    }

    fun unregisterBySource(source: SlashCommandSource, ownerId: String? = null) {
        entries.removeIf {
            it.command.source == source && (ownerId == null || it.command.ownerId == ownerId)
        }
    }

    fun registerProvider(provider: DynamicSlashCommandProvider): SlashCommandRegistration {
        providers.add(provider)
        return SlashCommandRegistration { providers.remove(provider) }
    }

    // 同步查询静态已注册命令（内置 + 已同步插件命令）。
    fun find(name: String): SlashCommand? {
        val normalized = normalizeName(name) ?: return null
        return entries.asSequence()
            .filter { it.command.name == normalized }
            .sortedWith(compareBy<Entry> { it.command.source.ordinal }.thenBy { it.token })
            .firstOrNull()?.command
    }

    // 完整查询（静态注册表优先，未命中时再查动态提供者如 Skill 目录）。
    suspend fun resolve(name: String): SlashCommand? {
        val normalized = normalizeName(name) ?: return null
        find(normalized)?.let { return it }
        for (provider in providers) {
            provider.findCommand(normalized)?.let { return it.copy(name = normalized) }
        }
        return null
    }

    // 列出全部静态命令（按来源优先级与名称排序、同名按优先级去重）。
    fun listStatic(): List<SlashCommand> {
        val seen = linkedMapOf<String, SlashCommand>()
        entries.asSequence()
            .sortedWith(compareBy<Entry> { it.command.source.ordinal }.thenBy { it.command.name }.thenBy { it.token })
            .forEach { seen.putIfAbsent(it.command.name, it.command) }
        return seen.values.toList()
    }

    // 列出全部可用命令（合并静态注册表与动态提供者，同名按 BUILTIN > PLUGIN > SKILL 去重）。
    suspend fun listAll(): List<SlashCommand> {
        val merged = linkedMapOf<String, SlashCommand>()
        listStatic().forEach { merged[it.name] = it }
        for (provider in providers) {
            provider.listCommands().forEach { raw ->
                val normalized = normalizeName(raw.name) ?: return@forEach
                val clean = raw.copy(name = normalized)
                val existing = merged[normalized]
                if (existing == null || clean.source.ordinal < existing.source.ordinal) {
                    merged[normalized] = clean
                }
            }
        }
        return merged.values.sortedWith(compareBy<SlashCommand> { it.source.ordinal }.thenBy { it.name })
    }

    companion object {
        val NAME_PATTERN = Regex("^[a-z][a-z0-9_-]{0,63}$")

        fun normalizeName(raw: String): String? {
            val clean = raw.trim().removePrefix("/").lowercase()
            return clean.takeIf { NAME_PATTERN.matches(it) }
        }

        // 解析用户输入首词：仅匹配首字符为 '/' 且命令名严格符合 [a-z][a-z0-9_-]{0,63} 的形式。
        // 含二级斜杠的文件路径（如 /usr/bin/env、/etc/hosts）因包含 '/' 不满足 NAME_PATTERN，直接返回 null 防误杀。
        fun parseSlashInput(rawText: String): Pair<String, String>? {
            val trimmed = rawText.trim()
            if (!trimmed.startsWith('/')) return null
            val body = trimmed.substring(1)
            val firstToken = body.takeWhile { !it.isWhitespace() }
            if (firstToken.isEmpty() || '/' in firstToken) return null
            val normalized = firstToken.lowercase()
            if (!NAME_PATTERN.matches(normalized)) return null
            val args = body.substring(firstToken.length).trim()
            return normalized to args
        }
    }
}
