package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.workenv.filecore.RootResolver
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import java.io.File

// 容器挂载视图路径策略（Android Proot 现行语义）：委托 RootResolver，行为零变化
internal class ContainerMountPathPolicy(
    private val resolver: RootResolver,
) : EnvironmentPathPolicy {

    override val defaultCwd: String = DEFAULT_WORKSPACE_CWD

    override fun isExplicit(raw: String): Boolean = RootResolver.isExplicit(raw)

    override fun resolve(cwd: String, raw: String): ResolvedPath {
        val resolved = resolver.resolve(cwd, raw)
        return ResolvedPath(
            root = resolved.root,
            rel = resolved.rel,
            prefix = resolved.prefix,
            skills = resolved.skills,
        )
    }

    override fun directory(raw: String): Pair<String, File>? = resolver.directory(raw)

    override fun target(path: ResolvedPath): File? =
        resolver.target(RootResolver.Resolved(path.root, path.rel, path.prefix, path.skills))

    override fun prefix(entry: WorkEnvFileEntry, resolved: ResolvedPath): WorkEnvFileEntry =
        entry.copy(relPath = resolved.prefix + entry.relPath)

    override fun resolveShellCwd(cwd: String, cwdFile: File?, raw: String?): Pair<String, File?> {
        if (raw?.startsWith("/") == true) return raw to resolver.directory(raw)?.second
        if (cwdFile == null) throw WorkEnvFileException("工作目录已失效，请在「绑定」页重新选择。")
        val logical = if (raw.isNullOrBlank()) cwd else cwd.trimEnd('/') + "/" + raw
        return logical to resolver.directory(logical)?.second
    }
}
