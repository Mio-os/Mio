package com.mine.mio.core.knowledge.search.ann

import java.io.File

// 向量近似检索索引契约：Android 由 core:knowledge-android 注入 USearchEngine（JNI），
// 纯 JVM 默认使用 NoOpAnnEngine（由 SQLite 分批精确扫描兜底）。
interface AnnIndex : AutoCloseable {
    val size: Int
    fun add(key: Long, vector: FloatArray)
    fun search(query: FloatArray, limit: Int): LongArray
    fun save(file: File)
}

interface AnnEngine {
    val available: Boolean
    fun create(dimensions: Int, capacity: Int): AnnIndex
    fun open(file: File, dimensions: Int): AnnIndex
}

object NoOpAnnEngine : AnnEngine {
    override val available: Boolean = false
    override fun create(dimensions: Int, capacity: Int): AnnIndex = error("ANN 引擎未启用")
    override fun open(file: File, dimensions: Int): AnnIndex = error("ANN 引擎未启用")
}
