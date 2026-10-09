package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexScript
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File

/**
 * 判据测试（2026-10-09 #33「一大块直接往下闪」）：复刻 [rememberDisplaySkinnedParts] 的帧序列
 * （DisplaySkin.kt:59-88 的 5 步：查缓存 → 初值判定 → 写 lastShown → 异步现算 → 写 shown），
 * 用**真素材**（`F:\ST\fs.md` 原文 + `F:\ST\预设\Izumi 1002.json` 的 `<options>` 脚本，
 * 该替换串 8272 字 / 218 行的 ```html 文档）验证：
 *
 *   皮肤一旦改写内容体量（此预设：183 字 → 8272 字），**每个 delta 都会回落原文**——
 *   因为 DisplaySkin.kt:62 拿「上一版皮肤」与「未命中原文」比 [sameSkinnedShape]（其要求
 *   `新原文.startsWith(旧文本)`，皮肤 ≠ 原文时恒假）⇒ 初值 = 原文（面板消失）⇒ 250ms 后
 *   异步算完再贴回（面板回来）⇒ 每去抖周期一次 ±8000 字整块爆缩 = 真机的「一整块往下闪」。
 *
 * 口径结论：判据该比**原文 vs 原文**（上一帧的原始 part 是否本帧原文的纯前缀），而不是
 * 「皮肤 vs 原文」——这正是 KDoc 既定意图（流式续接、不回落素文本），当前实现在「皮肤改写
 * 内容」时失效。输出表落盘 `D:\Mine\_dsh_repro\20261009\skin_flip_probe.txt`。
 */
class DisplaySkinFlipProbe {

    private val preset = File("F:\\ST\\预设\\Izumi 1002.json")
    private val rawFile = File("F:\\ST\\fs.md")
    private val outFile = File("D:\\Mine\\_dsh_repro\\20261009\\skin_flip_probe.txt")
    private val log = StringBuilder()

    @BeforeEach
    fun reset() = DisplayRegexPartCache.clearForTest()

    private fun scripts(): List<RegexScript> =
        StRegexMapper.mapPresetBuiltIn(Json.parseToJsonElement(preset.readText(Charsets.UTF_8)))
            .filter { !it.disabled }

    private fun content(parts: List<ChatMessagePart>) = (parts.single() as ChatMessagePart.Text).content

    private fun hasPanel(parts: List<ChatMessagePart>) = content(parts).contains("<!DOCTYPE html")

    /** DisplaySkin 初值判定（组合期，主线程，零正则；键分量 = 脚本表真实指纹）。 */
    private fun compose(
        raw: ChatMessagePart,
        scripts: List<RegexScript>,
        keep: List<ChatMessagePart>?,
    ): List<ChatMessagePart> {
        val cached = skinnedPartsIfCached(ChatRole.Assistant, listOf(raw), 0, DisplaySkinFingerprints.scriptsStamp(scripts), "")
        return if (cached.missing > 0 && keep != null && sameSkinnedShape(keep, cached.parts)) keep else cached.parts
    }

    @Test
    fun `逐 delta 帧序列：皮肤改写内容时面板反复消失又回来`() {
        assumeTrue(preset.exists() && rawFile.exists(), "缺本地素材，跳过")
        val full = rawFile.readText(Charsets.UTF_8)
        val all = scripts()
        val cut = full.indexOf("</options>")
        assertTrue(cut > 0, "素材里应有 </options>")

        val raws = listOf(
            "A 未闭合(<options> 未闭合)" to full.substring(0, cut),
            "B 闭合(面板首次落地)" to full,
            "C delta#1" to full + "\n\n补充一行正文。",
            "D delta#2" to full + "\n\n补充一行正文。\n\n再来一行。",
        )

        var keep: List<ChatMessagePart>? = null
        val initialLen = mutableListOf<Int>()
        val initialPanel = mutableListOf<Boolean>()
        val builtLen = mutableListOf<Int>()
        val builtPanel = mutableListOf<Boolean>()
        val stamp = DisplaySkinFingerprints.scriptsStamp(all)

        log.appendLine("帧  场景                          原文长  初值长  初值含面板  异步落地长  落地含面板")
        for ((label, text) in raws) {
            val raw = ChatMessagePart.Text(text)
            val initial = compose(raw, all, keep)
            keep = initial                                                    // DisplaySkin.kt:67
            val built = transformPartsCached(ChatRole.Assistant, listOf(raw), 0, all, stamp, "").parts
            keep = built                                                      // DisplaySkin.kt:87
            initialLen += content(initial).length
            initialPanel += hasPanel(initial)
            builtLen += content(built).length
            builtPanel += hasPanel(built)
            log.appendLine(
                "%-28s %7d %7d %11s %11d %10s".format(
                    label, text.length, content(initial).length, hasPanel(initial),
                    content(built).length, hasPanel(built),
                ),
            )
        }
        outFile.writeText(log.toString(), Charsets.UTF_8)

        // ① 帧 B：闭合瞬间，面板落进皮肤（体量暴涨）
        assertFalse(builtPanel[0], "帧 A 不该有面板（未闭合 = 正则不命中）")
        assertTrue(builtPanel[1], "帧 B 异步落地后应含 8272 字面板")
        assertTrue(builtLen[1] - builtLen[0] > 7000, "帧 B 体量应跳增 >7000 字（本次 +8146）")
        // ② 帧 C/D：此后每个 delta，初值又回落成「无面板原文」⇒ 与上一版皮肤（有面板）之间一次爆缩
        for (i in 2..3) {
            assertFalse(initialPanel[i], "帧 ${'C' + (i - 2)} 初值应回落为无面板原文（= 面板消失的闪烁）")
            assertTrue(initialLen[i] < builtLen[i] - 7000, "帧 ${'C' + (i - 2)} 初值体量应比皮肤少 7000+ 字")
        }
        // ③ 反证：判据若比「原文 vs 原文」，同样的帧序列不会回落
        assertTrue(
            sameSkinnedShape(listOf(ChatMessagePart.Text(full)), listOf(ChatMessagePart.Text(full + "\n\n补充一行正文。"))),
            "原文 vs 原文 的纯追加判定为真 —— 这才是 KDoc 意图（流式续接）",
        )
    }
}