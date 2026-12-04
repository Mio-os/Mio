package com.mine.mio.core.contentui.document

// 四坐标区间映射（S0 运行原文 ↔ S1 显示源 ↔ S2 解析预处理源 ↔ S3 可选文字）：
// 显式区分原样、替换、虚拟补全与不可逆变换范围，不以单点 toOriginalOffset 冒充双射。

enum class EndpointAffinity { LEADING, TRAILING }

enum class SpanRelation {
    IDENTITY,   // 逐字符原样对应，可线性偏移换算
    REPLACED,   // 已知区间替换（公式占位、HTML 实体、正则替换等），按整段来源范围映射
    VIRTUAL,    // 目标端虚拟插入（如流式临时闭合符、列表项目符），无真实源字符
    AMBIGUOUS,  // 多对一/重排/删除导致无法精确定位，显式降级为变换影响区间
}

data class MappedSpan(
    val span: SourceSpan,
    val relation: SpanRelation,
    val affinity: EndpointAffinity = EndpointAffinity.LEADING,
)

// 单段非恒等变换记录：from 在源坐标，to 在目标坐标；编辑表按 from.start / to.start 升序且互不重叠。
data class IntervalEdit(
    val from: SourceSpan,
    val to: SourceSpan,
    val relation: SpanRelation = SpanRelation.REPLACED,
)

// 分段线性区间映射：仅存储非恒等编辑片段，未命中段按 O(log N) 二分做恒等偏移换算（零逐字符对象分配）。
class PiecewiseIntervalMap(
    edits: List<IntervalEdit>,
    val fromLength: Int,
    val toLength: Int,
) {
    val edits: List<IntervalEdit> = edits.sortedBy { it.from.start }

    fun mapForward(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan {
        val clamped = clampSpan(span, fromLength)
        if (edits.isEmpty()) return MappedSpan(clampSpan(clamped, toLength), SpanRelation.IDENTITY, affinity)
        val startRes = mapPointForward(clamped.start, isEnd = false, emptySpan = clamped.isEmpty, affinity = affinity)
        val endRes = if (clamped.isEmpty) startRes else mapPointForward(clamped.end, isEnd = true, emptySpan = false, affinity = affinity)
        val lo = minOf(startRes.first, endRes.first).coerceIn(0, toLength)
        val hi = maxOf(startRes.second, endRes.second).coerceIn(lo, toLength)
        val relation = mergeRelation(startRes.third, endRes.third, crossesEdit(clamped, forward = true))
        return MappedSpan(SourceSpan(lo, hi), relation, affinity)
    }

    fun mapBackward(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan {
        val clamped = clampSpan(span, toLength)
        if (edits.isEmpty()) return MappedSpan(clampSpan(clamped, fromLength), SpanRelation.IDENTITY, affinity)
        val startRes = mapPointBackward(clamped.start, isEnd = false, emptySpan = clamped.isEmpty, affinity = affinity)
        val endRes = if (clamped.isEmpty) startRes else mapPointBackward(clamped.end, isEnd = true, emptySpan = false, affinity = affinity)
        val lo = minOf(startRes.first, endRes.first).coerceIn(0, fromLength)
        val hi = maxOf(startRes.second, endRes.second).coerceIn(lo, fromLength)
        val relation = mergeRelation(startRes.third, endRes.third, crossesEdit(clamped, forward = false))
        return MappedSpan(SourceSpan(lo, hi), relation, affinity)
    }

    private fun mapPointForward(
        offset: Int,
        isEnd: Boolean,
        emptySpan: Boolean,
        affinity: EndpointAffinity,
    ): Triple<Int, Int, SpanRelation> {
        var lo = 0
        var hi = edits.size - 1
        var lastBefore = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val e = edits[mid]
            val before = offset < e.from.start || (!emptySpan && isEnd && offset == e.from.start)
            val after = offset > e.from.end || (!emptySpan && !isEnd && offset == e.from.end)
            when {
                before -> hi = mid - 1
                after -> {
                    lastBefore = mid
                    lo = mid + 1
                }
                else -> {
                    if (offset == e.from.start && !isEnd && affinity == EndpointAffinity.LEADING && e.from.length > 0) {
                        return Triple(e.to.start, e.to.start, e.relation)
                    }
                    if (offset == e.from.end && (isEnd || affinity == EndpointAffinity.TRAILING) && e.from.length > 0) {
                        return Triple(e.to.end, e.to.end, e.relation)
                    }
                    return Triple(e.to.start, e.to.end, e.relation)
                }
            }
        }
        val delta = if (lastBefore >= 0) edits[lastBefore].to.end - edits[lastBefore].from.end else 0
        val mapped = (offset + delta).coerceIn(0, toLength)
        return Triple(mapped, mapped, SpanRelation.IDENTITY)
    }

    private fun mapPointBackward(
        offset: Int,
        isEnd: Boolean,
        emptySpan: Boolean,
        affinity: EndpointAffinity,
    ): Triple<Int, Int, SpanRelation> {
        var lo = 0
        var hi = edits.size - 1
        var lastBefore = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val e = edits[mid]
            val before = offset < e.to.start || (!emptySpan && isEnd && offset == e.to.start)
            val after = offset > e.to.end || (!emptySpan && !isEnd && offset == e.to.end)
            when {
                before -> hi = mid - 1
                after -> {
                    lastBefore = mid
                    lo = mid + 1
                }
                else -> {
                    if (e.relation == SpanRelation.VIRTUAL) {
                        val anchor = if (affinity == EndpointAffinity.LEADING) e.from.start else e.from.end
                        return Triple(anchor, anchor, SpanRelation.VIRTUAL)
                    }
                    if (offset == e.to.start && !isEnd && affinity == EndpointAffinity.LEADING && e.to.length > 0) {
                        return Triple(e.from.start, e.from.start, e.relation)
                    }
                    if (offset == e.to.end && (isEnd || affinity == EndpointAffinity.TRAILING) && e.to.length > 0) {
                        return Triple(e.from.end, e.from.end, e.relation)
                    }
                    return Triple(e.from.start, e.from.end, e.relation)
                }
            }
        }
        val delta = if (lastBefore >= 0) edits[lastBefore].from.end - edits[lastBefore].to.end else 0
        val mapped = (offset + delta).coerceIn(0, fromLength)
        return Triple(mapped, mapped, SpanRelation.IDENTITY)
    }

    private fun crossesEdit(span: SourceSpan, forward: Boolean): SpanRelation? {
        if (span.isEmpty) return null
        var worst: SpanRelation? = null
        for (e in edits) {
            val target = if (forward) e.from else e.to
            if (target.start >= span.end) break
            if (target.end > span.start) {
                worst = combineRelation(worst, e.relation)
            }
        }
        return worst
    }

    private fun clampSpan(span: SourceSpan, limit: Int): SourceSpan {
        val s = span.start.coerceIn(0, limit)
        val e = span.end.coerceIn(s, limit)
        return SourceSpan(s, e)
    }

    companion object {
        fun identity(length: Int): PiecewiseIntervalMap = PiecewiseIntervalMap(emptyList(), length, length)

        // 不可逆整体变换（如复杂正则重排）：显式声明为 AMBIGUOUS，绝不伪装成精确映射。
        fun ambiguous(fromLength: Int, toLength: Int): PiecewiseIntervalMap = PiecewiseIntervalMap(
            edits = listOf(IntervalEdit(SourceSpan(0, fromLength), SourceSpan(0, toLength), SpanRelation.AMBIGUOUS)),
            fromLength = fromLength,
            toLength = toLength,
        )

        // 串联两段分段线性映射（A→B 与 B→C ⇒ A→C），保留全部未触碰原样区段的精确偏移。
        fun compose(first: PiecewiseIntervalMap, second: PiecewiseIntervalMap): PiecewiseIntervalMap {
            if (first.edits.isEmpty()) return second
            if (second.edits.isEmpty()) return first
            val raw = ArrayList<IntervalEdit>(first.edits.size + second.edits.size)
            for (e in first.edits) {
                val mappedTo = second.mapForward(e.to)
                raw += IntervalEdit(e.from, mappedTo.span, combineRelation(e.relation, mappedTo.relation))
            }
            for (e in second.edits) {
                val mappedFrom = first.mapBackward(e.from)
                raw += IntervalEdit(mappedFrom.span, e.to, combineRelation(mappedFrom.relation, e.relation))
            }
            raw.sortWith(compareBy<IntervalEdit> { it.from.start }.thenBy { it.to.start })
            val merged = ArrayList<IntervalEdit>(raw.size)
            for (e in raw) {
                val prev = merged.lastOrNull()
                if (prev != null && (e.from.start < prev.from.end || e.to.start < prev.to.end ||
                        (e.from.start == prev.from.end && e.to.start == prev.to.end &&
                            (e.from.isEmpty || prev.from.isEmpty || e.to.isEmpty || prev.to.isEmpty)))
                ) {
                    merged[merged.lastIndex] = IntervalEdit(
                        from = SourceSpan(minOf(prev.from.start, e.from.start), maxOf(prev.from.end, e.from.end)),
                        to = SourceSpan(minOf(prev.to.start, e.to.start), maxOf(prev.to.end, e.to.end)),
                        relation = combineRelation(prev.relation, e.relation),
                    )
                } else {
                    merged += e
                }
            }
            return PiecewiseIntervalMap(merged, first.fromLength, second.toLength)
        }

        // UTF-16 代理对边界守护：禁止切在高低代理之间。
        fun clampToCodePointBoundary(text: CharSequence, offset: Int, affinity: EndpointAffinity): Int {
            val clamped = offset.coerceIn(0, text.length)
            if (clamped > 0 && clamped < text.length &&
                Character.isHighSurrogate(text[clamped - 1]) &&
                Character.isLowSurrogate(text[clamped])
            ) {
                return if (affinity == EndpointAffinity.LEADING) clamped - 1 else clamped + 1
            }
            return clamped
        }
    }
}

private fun combineRelation(a: SpanRelation?, b: SpanRelation?): SpanRelation {
    if (a == null) return b ?: SpanRelation.IDENTITY
    if (b == null) return a
    return when {
        a == SpanRelation.AMBIGUOUS || b == SpanRelation.AMBIGUOUS -> SpanRelation.AMBIGUOUS
        a == SpanRelation.VIRTUAL && b == SpanRelation.VIRTUAL -> SpanRelation.VIRTUAL
        a == SpanRelation.IDENTITY && b == SpanRelation.IDENTITY -> SpanRelation.IDENTITY
        else -> SpanRelation.REPLACED
    }
}

private fun mergeRelation(a: SpanRelation, b: SpanRelation, middle: SpanRelation?): SpanRelation =
    combineRelation(combineRelation(a, b), middle)

// 完整四坐标映射容器：串联 S0→S1→S2→S3，支持任意相邻或跨层区间换算。
// s2ToS3 支持按需懒构建：流式编译期零选区遍历开销，仅在长按选字或坐标换算访问时按不可变块快照精确求值。
class MarkdownSourceMap private constructor(
    val s0ToS1: PiecewiseIntervalMap,
    val s1ToS2: PiecewiseIntervalMap,
    private val s2ToS3Lazy: Lazy<PiecewiseIntervalMap>,
) {
    constructor(
        s0ToS1: PiecewiseIntervalMap,
        s1ToS2: PiecewiseIntervalMap,
        s2ToS3: PiecewiseIntervalMap,
    ) : this(s0ToS1, s1ToS2, lazyOf(s2ToS3))

    val s2ToS3: PiecewiseIntervalMap by s2ToS3Lazy

    internal val isSelectionMapBuilt: Boolean get() = s2ToS3Lazy.isInitialized()

    fun s2ToS1(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan =
        s1ToS2.mapBackward(span, affinity)

    fun s1ToS2(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan =
        s1ToS2.mapForward(span, affinity)

    fun s3ToS1(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan {
        val s2 = s2ToS3.mapBackward(span, affinity)
        val s1 = s1ToS2.mapBackward(s2.span, s2.affinity)
        return MappedSpan(s1.span, combineRelation(s2.relation, s1.relation), s1.affinity)
    }

    fun s3ToS0(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan {
        val s1 = s3ToS1(span, affinity)
        val s0 = s0ToS1.mapBackward(s1.span, s1.affinity)
        return MappedSpan(s0.span, combineRelation(s1.relation, s0.relation), s0.affinity)
    }

    fun s1ToS3(span: SourceSpan, affinity: EndpointAffinity = EndpointAffinity.LEADING): MappedSpan {
        val s2 = s1ToS2.mapForward(span, affinity)
        val s3 = s2ToS3.mapForward(s2.span, s2.affinity)
        return MappedSpan(s3.span, combineRelation(s2.relation, s3.relation), s3.affinity)
    }

    override fun equals(other: Any?): Boolean = this === other || (
        other is MarkdownSourceMap &&
            s0ToS1 == other.s0ToS1 &&
            s1ToS2 == other.s1ToS2 &&
            s2ToS3 == other.s2ToS3
        )

    override fun hashCode(): Int {
        var result = s0ToS1.hashCode()
        result = 31 * result + s1ToS2.hashCode()
        result = 31 * result + s2ToS3.hashCode()
        return result
    }

    companion object {
        fun lazy(
            s0ToS1: PiecewiseIntervalMap,
            s1ToS2: PiecewiseIntervalMap,
            buildS2ToS3: () -> PiecewiseIntervalMap,
        ): MarkdownSourceMap = MarkdownSourceMap(
            s0ToS1 = s0ToS1,
            s1ToS2 = s1ToS2,
            s2ToS3Lazy = kotlin.lazy(LazyThreadSafetyMode.PUBLICATION, buildS2ToS3),
        )

        fun identity(length: Int): MarkdownSourceMap {
            val id = PiecewiseIntervalMap.identity(length)
            return MarkdownSourceMap(id, id, id)
        }
    }
}
