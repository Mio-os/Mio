package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// 富内容渲染进程崩溃恢复真机实测：用自杀载荷撑爆渲染进程，验证宿主 onRenderProcessGone
// 销毁重建后下一渲染照常 Ready。
@RunWith(AndroidJUnit4::class)
class RichContentCrashRecoveryTest {

    @Test
    fun 渲染进程自毁后宿主重建下一渲染照常Ready() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val host = RichContentHost(context)

        // 阶段一：自杀载荷（唯一源 ⇒ 仓必空必真渲染）
        val oomSpec = RichRenderSpec(
            id = RichBlockId(messageId = "crash-oom-${System.nanoTime()}", partIndex = 0, ordinal = 0),
            language = "html",
            source = OOM_HTML,
            widthPx = 512,
            themeStamp = "light",
        )
        val phase1Start = android.os.SystemClock.elapsedRealtime()
        withContext(Dispatchers.Main) { host.coordinator.request(oomSpec) }
        val phase1 = withTimeout(45_000) {
            host.coordinator.stateFor(oomSpec.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        val phase1Ms = android.os.SystemClock.elapsedRealtime() - phase1Start
        val landed = phase1 is RichBlockState.Failed && phase1Ms < 12_000 // 快败 = invalidate 路径（非 15s 截止）
        println("SPIKE|CRASH_PHASE1=${if (phase1 is RichBlockState.Failed) "Failed" else "Ready"}|${phase1Ms}ms|landed=$landed")

        // 阶段二：正常页（新块新源 = 新代次）——崩溃落地则经重建的新 WebView/新渲染进程
        val recoverSpec = RichRenderSpec(
            id = RichBlockId(messageId = "crash-recover-${System.nanoTime()}", partIndex = 0, ordinal = 0),
            language = "html",
            source = RECOVERY_HTML,
            widthPx = 512,
            themeStamp = "light",
        )
        withContext(Dispatchers.Main) { host.coordinator.request(recoverSpec) }
        val phase2 = withTimeout(60_000) {
            host.coordinator.stateFor(recoverSpec.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        println("SPIKE|CRASH_PHASE2=${if (phase2 is RichBlockState.Ready) "Ready" else "Failed"}")
        assertTrue("崩溃恢复失败：下一渲染应 Ready，实际 $phase2", phase2 is RichBlockState.Ready)
    }

    private companion object {
        // 自杀载荷：三连策略逐级撑爆渲染进程内存（ArrayBuffer / JS 堆数组 / DOM 节点）。
        private val OOM_HTML = """
            <!DOCTYPE html><html><head><meta charset="utf-8"></head>
            <body><p style="font-family:sans-serif">OOM</p>
            <script>
            (function(){
              var sink=[];
              try{for(;;){sink.push(new ArrayBuffer(67108864));}}catch(e){}
              try{var b=[];for(;;){b.push(new Array(1048576).fill(1.1));}}catch(e){}
              try{var d=document.body;for(;;){d.appendChild(document.createElement('div'));}}catch(e){}
            })();
            </script></body></html>
        """.trimIndent()

        // 恢复验证页：常规状态卡（同 B E2E 口径，着色内容可断言渲染真实发生）。
        private val RECOVERY_HTML = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><style>
            body{margin:0;font-family:sans-serif;background:#fef7ff;}
            .bar{height:14px;background:#6750A4;border-radius:7px;width:60%;}
            h3{color:#6750A4;margin:8px 0;}
            </style></head><body><div style="padding:12px">
            <h3>恢复验证</h3><div class="bar"></div><p>recovered</p>
            </div></body></html>
        """.trimIndent()
    }
}
