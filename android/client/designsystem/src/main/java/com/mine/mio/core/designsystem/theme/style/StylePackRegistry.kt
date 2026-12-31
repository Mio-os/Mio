package com.mine.mio.core.designsystem.theme.style

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 开放式 `StylePack` 唯一注册与解析中心（L2A 内核零具体内置包硬编码）：
 * - 宿主装配层必须通过 [StyleSystemBootstrap.initialize] 注册内置包与显式 [primaryPackId]；
 * - 未装配前访问 [primaryPackId]、[builtIn]、[allVisible]、[resolve] 立即抛出 [IllegalStateException]（Fail-Fast）；
 * - 动态注册 [register] 执行全量 Fail-Closed 校验，违规抛出 [StylePackValidationException] 且零变更状态。
 */
object StylePackRegistry {
    private val lock = Any()
    private var _initialized: Boolean = false
    private var _primaryPackId: String? = null
    private var _reservedLegacyIds: Set<String> = emptySet()
    private val builtInList = ArrayList<StylePack>()
    private val builtInById = LinkedHashMap<String, StylePack>()
    private val customRegistry = LinkedHashMap<String, StylePack>()
    private val _revision = MutableStateFlow(0)

    /** 动态注册/注销版本号：Compose 宿主与设置页订阅此流即可在热插拔风格包时实时响应。 */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    val isInitialized: Boolean
        get() = synchronized(lock) { _initialized }

    val primaryPackId: String
        get() = synchronized(lock) {
            _primaryPackId
                ?: error("StyleSystemBootstrap.initialize() has not been called before accessing primaryPackId")
        }

    val builtIn: List<StylePack>
        get() = synchronized(lock) {
            ensureInitializedLocked()
            builtInList.toList()
        }

    internal val reservedLegacyIds: Set<String>
        get() = synchronized(lock) { _reservedLegacyIds }

    internal fun initializeBuiltIns(
        primaryPackId: String,
        packs: List<StylePack>,
        reservedLegacyIds: Set<String> = emptySet(),
    ) {
        require(packs.isNotEmpty()) { "StyleSystemBootstrap requires at least one built-in StylePack" }
        val normalizedLegacy = reservedLegacyIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val seenIds = LinkedHashSet<String>(packs.size)
        for (pack in packs) {
            validateStylePack(pack, reservedBuiltInIds = seenIds, reservedLegacyIds = normalizedLegacy)
            seenIds.add(pack.id)
        }
        require(primaryPackId in seenIds) {
            "primaryPackId '$primaryPackId' must be present in builtInPacks ($seenIds)"
        }
        val primaryPack = packs.first { it.id == primaryPackId }
        require(!primaryPack.isDebugOnly) {
            "primaryPackId '$primaryPackId' must not be a debug-only StylePack"
        }

        synchronized(lock) {
            builtInList.clear()
            builtInById.clear()
            for (pack in packs) {
                builtInList.add(pack)
                builtInById[pack.id] = pack
                customRegistry.remove(pack.id)
            }
            _primaryPackId = primaryPackId
            _reservedLegacyIds = normalizedLegacy
            _initialized = true
        }
        _revision.update { it + 1 }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            _initialized = false
            _primaryPackId = null
            _reservedLegacyIds = emptySet()
            builtInList.clear()
            builtInById.clear()
            customRegistry.clear()
        }
        _revision.update { it + 1 }
    }

    fun register(pack: StylePack) {
        val (builtInIdsSnapshot, legacyIdsSnapshot) = synchronized(lock) {
            ensureInitializedLocked()
            builtInById.keys.toSet() to _reservedLegacyIds
        }
        validateStylePack(
            pack,
            reservedBuiltInIds = builtInIdsSnapshot,
            reservedLegacyIds = legacyIdsSnapshot,
        )
        val normalizedId = pack.id
        val changed = synchronized(lock) {
            ensureInitializedLocked()
            if (normalizedId in builtInById) {
                throw StylePackValidationException(
                    pack.id,
                    listOf("Cannot override built-in StylePack id: '$normalizedId'"),
                )
            }
            val previous = customRegistry.put(normalizedId, pack)
            previous != pack
        }
        if (changed) {
            _revision.update { it + 1 }
        }
    }

    fun unregister(id: String): Boolean {
        val normalizedId = id.trim()
        if (normalizedId.isEmpty()) return false
        val removed = synchronized(lock) {
            if (normalizedId in builtInById) return false
            customRegistry.remove(normalizedId) != null
        }
        if (removed) {
            _revision.update { it + 1 }
        }
        return removed
    }

    fun allVisible(includeDebug: Boolean = false): List<StylePack> = synchronized(lock) {
        ensureInitializedLocked()
        val merged = ArrayList<StylePack>(builtInList.size + customRegistry.size)
        for (pack in builtInList) {
            if (includeDebug || !pack.isDebugOnly) merged.add(pack)
        }
        for (pack in customRegistry.values) {
            if (includeDebug || !pack.isDebugOnly) merged.add(pack)
        }
        merged
    }

    fun resolve(id: String = primaryPackId): StylePack = synchronized(lock) {
        ensureInitializedLocked()
        val primaryId = _primaryPackId
            ?: error("StyleSystemBootstrap.initialize() has not been called before resolving '$id'")
        val trimmed = id.trim()
        val targetId = if (trimmed.isEmpty() || trimmed in _reservedLegacyIds) {
            primaryId
        } else {
            trimmed
        }
        builtInById[targetId]?.let { return it }
        customRegistry[targetId]?.let { return it }
        builtInById[primaryId]
            ?: error("Configured primaryPackId '$primaryId' is missing from StylePackRegistry")
    }

    private fun ensureInitializedLocked() {
        check(_initialized && _primaryPackId != null) {
            "StyleSystemBootstrap.initialize() has not been called"
        }
    }
}
