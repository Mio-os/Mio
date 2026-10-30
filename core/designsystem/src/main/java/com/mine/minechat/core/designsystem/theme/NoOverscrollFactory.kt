package com.mine.minechat.core.designsystem.theme

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

/**
 * **空回弹工厂**：把 overscroll 彻底关成「硬边界」（用户令「感觉太弹了」，默认关，对齐 rikkahub）。
 *
 * ## 为什么不能用 `LocalOverscrollFactory provides null`
 * Compose Foundation 1.12 的 `ScrollableDefaults.overscrollEffect()` 取值顺序是
 * **先读 `LocalOverscrollFactory`，为 null 时回落到旧机制 `LocalOverscrollConfiguration`**
 * （见 `AndroidOverscroll_androidKt.defaultOverscrollFactory` 接收 `CompositionLocalAccessorScope`，
 * 正是为了在 factory 缺失时回读 config）。而 `LocalOverscrollConfiguration` 的默认值**仍然开启回弹**
 * ⇒ `provides null` 只是把控制权交还给旧机制，**视觉上照旧回弹**
 * （2026-10-30 用户实测「默认关闭但一直在回弹」的真因）。
 *
 * 所以必须**提供一个真实存在、但什么都不做的 factory**：滚动增量原样返回（不产生位移）、
 * fling 原样交还（不追加动画）、`isInProgress` 恒 false（不驱动任何视觉）。
 */
internal object NoOverscrollFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = NoOverscrollEffect

    // 接口把 equals/hashCode 声明成抽象成员（Kotlin 编译器不自动继承 object 的实现）
    override fun equals(other: Any?): Boolean = other is NoOverscrollFactory
    override fun hashCode(): Int = NoOverscrollFactory::class.hashCode()
}

/**
 * 无副作用的 overscroll 效果：滚动/惯性**原样透传**，不插入任何位移或动画。
 * 与 Foundation 内部 `ScrollableDefaults.NoOpOverscrollEffect` 同语义（该类包私有，故自建）。
 */
private object NoOverscrollEffect : OverscrollEffect {

    /** 滚动增量：原样交给 performScroll（不消费、不补偿）。 */
    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset = performScroll(delta)

    /** 惯性：全部速度原样交还滚动系统（不追加回弹动画）。 */
    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        performFling(velocity)
    }

    /** 恒 false：永不处于「回弹中」，因此不触发任何拉伸/发光视觉。 */
    override val isInProgress: Boolean get() = false

    /** 不挂任何视觉节点。 */
    override val effectModifier: Modifier get() = Modifier
}
