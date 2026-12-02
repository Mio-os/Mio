package com.mine.mio.core.knowledge.di

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.knowledge.KnowledgeBaseRepositoryImpl
import com.mine.mio.core.knowledge.KnowledgeIndexRepositoryImpl
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.search.KnowledgeFtsIndex
import com.mine.mio.core.knowledge.search.ann.AnnEngine
import com.mine.mio.core.knowledge.search.ann.AnnIndexStore
import com.mine.mio.core.knowledge.search.ann.NoOpAnnEngine
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

// 知识库跨平台装配核心（Android / Windows / Linux 共用）。
fun knowledgeCoreModule(
    builder: Scope.() -> RoomDatabase.Builder<KnowledgeDatabase>,
    cacheDir: Scope.() -> File,
    databaseFile: Scope.() -> File,
    annEngine: Scope.() -> AnnEngine = { NoOpAnnEngine },
    driver: SQLiteDriver = BundledSQLiteDriver(),
): Module = module {
    single {
        builder()
            .setDriver(driver)
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(connection: SQLiteConnection) {
                    connection.prepare("PRAGMA foreign_keys = ON").use { it.step() }
                    connection.prepare("PRAGMA journal_mode = WAL").use { it.step() }
                    connection.prepare("PRAGMA synchronous = NORMAL").use { it.step() }
                    connection.prepare("PRAGMA busy_timeout = 5000").use { it.step() }
                }
            })
            .addCallback(KnowledgeFtsIndex.callback())
            .build()
    }
    single { get<KnowledgeDatabase>().knowledgeBaseDao() }
    single { get<KnowledgeDatabase>().knowledgeDocumentDao() }
    single { get<KnowledgeDatabase>().knowledgeChunkDao() }
    single {
        val dbFile = databaseFile()
        AnnIndexStore(
            root = File(cacheDir(), "knowledge-ann"),
            databaseIdentity = { databaseFileIdentity(dbFile) },
            engine = annEngine(),
        )
    }
    single { KnowledgeBaseRepositoryImpl(get(), get()) }
    single<KnowledgeBaseRepository>(named("local_backend")) { get<KnowledgeBaseRepositoryImpl>() }
    single<KnowledgeBaseRepository> { get<KnowledgeBaseRepositoryImpl>() }
    single {
        KnowledgeIndexRepositoryImpl(
            get(),
            get(),
            get(),
            getOrNull(named("local_backend")) ?: get(),
            getOrNull(named("local_backend")) ?: get(),
            get(),
        )
    }
    single<KnowledgeIndexRepository>(named("local_backend")) { get<KnowledgeIndexRepositoryImpl>() }
    single<KnowledgeIndexRepository> { get<KnowledgeIndexRepositoryImpl>() }
}

private fun databaseFileIdentity(file: File): String? = runCatching {
    if (!file.isFile) return@runCatching null
    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    attrs.fileKey()?.toString() ?: "${attrs.creationTime().toMillis()}-${file.length()}-${file.lastModified()}"
}.getOrNull()
