package com.mine.minechat.core.designsystem.theme

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

// 空回弹工厂：把 overscroll 关成「硬边界」；factory 缺失会回落默认回弹，故须提供真实但不做事的实例
internal object NoOverscrollFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = NoOverscrollEffect

    // 接口把 equals/hashCode 声明成抽象成员（Kotlin 编译器不自动继承 object 的实现）
    override fun equals(other: Any?): Boolean = other is NoOverscrollFactory
    override fun hashCode(): Int = NoOverscrollFactory::class.hashCode()
}

// 无副作用的 overscroll 效果：滚动/惯性原样透传，不插入任何位移或动画
private object NoOverscrollEffect : OverscrollEffect {

    // 滚动增量：原样交给 performScroll
    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset = performScroll(delta)

    // 惯性：全部速度原样交还滚动系统
    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        performFling(velocity)
    }

    // 恒 false：永不处于「回弹中」，不触发任何视觉
    override val isInProgress: Boolean get() = false

    // 不挂任何视觉节点
    override val effectModifier: Modifier get() = Modifier
}
