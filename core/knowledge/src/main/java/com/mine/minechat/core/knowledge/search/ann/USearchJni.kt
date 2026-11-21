package com.mine.minechat.core.knowledge.search.ann

import java.io.File

internal interface AnnIndex : AutoCloseable {
    val size: Int
    fun add(key: Long, vector: FloatArray)
    fun search(query: FloatArray, limit: Int): LongArray
    fun save(file: File)
}

internal interface AnnEngine {
    val available: Boolean
    fun create(dimensions: Int, capacity: Int): AnnIndex
    fun open(file: File, dimensions: Int): AnnIndex
}

internal object USearchEngine : AnnEngine {
    override val available: Boolean by lazy {
        try {
            System.loadLibrary("minechat_usearch")
            true
        } catch (_: LinkageError) {
            false
        }
    }

    override fun create(dimensions: Int, capacity: Int): AnnIndex =
        NativeAnnIndex(USearchJni.create(dimensions, capacity))

    override fun open(file: File, dimensions: Int): AnnIndex =
        NativeAnnIndex(USearchJni.open(file.absolutePath, dimensions))
}

private class NativeAnnIndex(private val handle: Long) : AnnIndex {
    init {
        check(handle != 0L) { "USearch index initialization failed" }
    }

    override val size: Int get() = USearchJni.size(handle)
    override fun add(key: Long, vector: FloatArray) = USearchJni.add(handle, key, vector)
    override fun search(query: FloatArray, limit: Int): LongArray = USearchJni.search(handle, query, limit)
    override fun save(file: File) = USearchJni.save(handle, file.absolutePath)
    override fun close() = USearchJni.close(handle)
}

internal object USearchJni {
    @JvmStatic external fun create(dimensions: Int, capacity: Int): Long
    @JvmStatic external fun open(path: String, dimensions: Int): Long
    @JvmStatic external fun size(handle: Long): Int
    @JvmStatic external fun add(handle: Long, key: Long, vector: FloatArray)
    @JvmStatic external fun search(handle: Long, query: FloatArray, limit: Int): LongArray
    @JvmStatic external fun save(handle: Long, path: String)
    @JvmStatic external fun close(handle: Long)
}
