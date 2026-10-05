package com.mine.minechat.core.domain.prompt.pipeline

import org.junit.jupiter.api.Test
import java.io.File

/**
 * 推算跑手入口（无断言，纯产出）：扫用例目录 `*.case.json` → [PipelineDeriveRunner]
 * 全链推算 → 打印 stdout + 写 `out/<id>.txt`。
 *
 * 专用任务 `./gradlew :core:domain:derive`（stdout 直通控制台，`-PderiveDir=` 换目录）；
 * 常规 `:core:domain:test` 也会顺带跑（目录不存在则安静跳过，不影响任何断言测试）。
 */
class PipelineDeriveRunnerTest {

    @Test
    fun `derive all cases`() {
        val dir = deriveDir()
        println("推算用例目录: ${dir.absolutePath}")
        if (!dir.isDirectory) {
            println("（目录不存在，跳过——放入 *.case.json 用例后重跑）")
            return
        }
        val results = PipelineDeriveRunner.runDir(dir)
        if (results.isEmpty()) println("（无 *.case.json 用例，跳过）")
        results.forEach { (id, report) ->
            println()
            println(report)
            println("（已写出 → ${File(dir, "out/$id.txt").absolutePath}）")
        }
    }

    /** 目录解析：derive 任务注入的绝对路径优先；裸跑 test 回落仓库固定位置（Gradle 测试工作目录 = 模块目录）。 */
    private fun deriveDir(): File =
        System.getProperty("derive.dir")?.let(::File)
            ?: File("../../design/testcases/pipeline")
}
