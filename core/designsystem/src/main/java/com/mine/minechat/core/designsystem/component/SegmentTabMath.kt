package com.mine.minechat.core.designsystem.component

import kotlin.math.abs

/**
 * 页签跟随进度的**纯数学**（无 Compose 依赖，故可纯 JVM 测）。
 *
 * ## 为什么单独成件
 *
 * 这两条公式原先内联在 Composable 里。内联的后果是：想测它们只能**在测试里再抄一遍公式**——
 * 那种测试是假的（改坏生产代码它照样绿）。抽到这里之后，生产与测试**调用同一份实现**，
 * 测试才真正守得住「拖到中间时观感对不对」。
 *
 * ## 两条规则
 *
 * 1. **指示器位置** = `progress × stride`（progress 是「第几页 + 小数偏移」的连续值）；
 * 2. **文字高亮权重** = `1 − |progress − 该格序号|`，夹到 `0..1`——
 *    拖到 50% 时两格各 0.5 亮、拖到整页时该格 1 其余 0。
 *
 * 两条的错误形态都是**静默的**：权重曲线算错只是「颜色亮度怪」，不报错、真机上也不容易
 * 一眼看出是公式问题，所以值得钉死。
 */
internal object SegmentTabMath {

    /**
     * 指示器左边位置（px）。
     *
     * @param progressLocal 窗口内连续进度（已减去窗口起点）
     * @param stridePx 格距（格宽 + 间距）
     */
    fun indicatorLeft(progressLocal: Float, stridePx: Float): Float = progressLocal * stridePx

    /**
     * 某格的高亮权重：0 = 完全未选中色、1 = 完全选中色。
     *
     * 用「距离最近格位」而非「是否选中」，才能让拖动过程连续变色。
     * 越界时夹取，保证下游拿到的颜色插值参数永远合法。
     */
    fun emphasis(progress: Float, index: Int): Float =
        (1f - abs(progress - index)).coerceIn(0f, 1f)
}
