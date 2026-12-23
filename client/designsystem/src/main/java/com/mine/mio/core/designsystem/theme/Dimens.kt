package com.mine.mio.core.designsystem.theme

import androidx.compose.ui.unit.dp

// 全局基础尺寸与系统硬底线：
// - 动态随 UI 风格（StyleKit）替换的槽位统一优先通过 `MaterialTheme.mioSpacing` / `mioShapes` / `mioIcons` / `mioControls` / `mioBorders` 读取；
// - 本对象承载默认风格的底层基准值与不可破坏的系统硬底线（如最小触控热区、对话框安全边界），并保持非 Composable 上下文兼容。
object Dimens {
    val spacingXxs = 2.dp
    val spacingXs = 4.dp
    val spacingSm = 6.dp
    val spacingS = 8.dp
    val spacingCompact = 10.dp
    val spacingM = 12.dp
    val spacingL = 16.dp
    val spacingLg = 20.dp
    val spacingXl = 24.dp

    // 标准图标尺寸档位（对齐桌面端 --mio-icon-xs..xl）
    val iconXs = 14.dp
    val iconSmall = 16.dp
    val iconSmMd = 18.dp
    // 独立图标尺寸（设置页条目左侧图标等）
    val iconMedium = 24.dp
    // 圆形按钮内嵌图标尺寸（主聊天页「＋」/「发送」）
    val circleButtonIconMedium = 20.dp

    // 基础圆角与描边基准
    val radiusXs = 6.dp
    val borderHairline = 1.dp
    val borderStrong = 2.dp

    // 标准控件高度与 WCAG/HIG 最小触控热区硬底线（风格 2 禁止低于此值）
    val controlHeightXs = 28.dp
    val touchTargetMin = 44.dp

    // 通用弹层与对话框安全宽度约束（与桌面端 --mio-dialog-w-* / --mio-popover-max-h 对齐）
    val dialogMinWidth = 280.dp
    val dialogMaxWidthSm = 360.dp
    val dialogMaxWidthMd = 460.dp
    val dialogMaxWidthLg = 560.dp
    val popoverMaxHeight = 420.dp

    val avatarSize = 48.dp
    // FAB(56dp) + 留白
    val fabClearance = 88.dp

    // 页面内容距屏幕左右两侧的固定留白；需不同尺寸时才在局部覆盖
    val pageSideInset = 16.dp

    // 页面内容底部留白：滚动到底时最后一项与屏幕（导航条）之间留空隙（8dp）。
    val pageBottomInset = 8.dp

    // ── 实体图标（ui/component/EntityIcon · 全项目列表行首统一分发器）──
    val entityIconBase = 32.dp
    val entityIconSize = 24.dp

    // ── 公共单选候选项行（ui/component/EntityOptionRow · 绑定类弹窗统一行）──
    // 行首首字圆头像直径（对齐侧边栏切换助手/绑定弹窗的 32dp 档）
    val entityOptionRowAvatarSize = 32.dp

    // ── CardGroup 分组气泡（公共组件 ui/component/CardGroup）──
    // 首/尾 item 外圆角、中间 item 内圆角、相邻 item 间空隙，三者叠加成「多 item 融合大气泡」。
    val cardGroupCorner = 20.dp
    val cardGroupInnerCorner = 4.dp
    val cardGroupItemSpacing = 2.dp
    // 分组小标题（title）的左缩进与上下留白
    val cardGroupTitleStart = 4.dp
    val cardGroupTitleVertical = 8.dp
    // 气泡内子标题（header）的左缩进与上下留白
    val cardGroupHeaderStart = 16.dp
    val cardGroupHeaderTop = 6.dp
    val cardGroupHeaderBottom = 4.dp

    // ── 公共 EntityCard 类卡片（ui/component/EntityCard）──
    // 卡片水平内边距 16dp / 竖直内边距 12dp / 元素间隔 12dp / 行尾三点槽 40dp（与双行文字同高，单双行统一 64dp）
    // 徽标圆角 4dp + 内边距 6×2（全项目列表气泡统一标准）
    val entityCardPadding = 16.dp
    val entityCardPaddingV = 12.dp
    val entityCardMoreSize = 40.dp
    val entityCardContentGap = 12.dp
    val entityCardBadgeCorner = 4.dp
    val entityCardBadgePaddingH = 6.dp
    val entityCardBadgePaddingV = 2.dp
    // 公共列表卡左侧 40dp 圆形单选槽（自定义外观 / 服务器节点 / 桌宠动画包统一口径）
    val entitySelectCircleSize = 40.dp
    val entitySelectIconSize = 18.dp
    val entitySelectStrokeWidth = 1.dp
    val entitySelectSpinnerStrokeWidth = 2.dp

    // ── 公共 BottomCreateToolbar（ui/component/BottomCreateToolbar）──
    // 底部悬浮「创建」胶囊按钮：高度 / 投影 / 水平内边距
    val createToolbarHeight = 56.dp
    val createToolbarElevation = 3.dp
    val createToolbarContentPadding = 20.dp

    // ── 公共编辑表单（ui/component/EditorFields）──
    val editorFieldCorner = 12.dp
    val editorFieldPaddingH = 14.dp
    val editorFieldPaddingV = 12.dp

    // ── 公共值胶囊（component/ValuePill · 设置类行尾「当前值」）──
    // 32dp 高 + 12dp 左右内衬 = 全圆角小气泡（助手模型配置页、偏好外观页、全局配置页三处同口径）
    val valuePillHeight = 32.dp
    val valuePillPaddingH = 12.dp

    // 公共紧凑输入框（CompactTextField · 档位行/表格化多框场景）：
    // 与 M3 OutlinedTextField 明确分家，两处档位表统一到此口径
    val compactFieldCorner = 8.dp
    val compactFieldMinHeight = 36.dp
    val compactFieldPaddingH = 10.dp

    // 公共光标跟随输入框圆角统一走 editorFieldCorner（与单行同口径，同字段卡内不得两档）

    // ── 公共分段页签条──
    // 容器高 = segmentTabHeight + innerPadding×2 = 44 → corner 22 即全圆药丸
    val segmentTabCorner = 22.dp
    val segmentTabInnerPadding = 4.dp
    val segmentTabGap = 4.dp
    // 选中段高 36 → corner 18 即药丸
    val segmentTabButtonCorner = 18.dp
    // 分段高度 36（容器 44dp = iOS HIG 44pt 触控甜区）+ 分段文字水平内衬
    val segmentTabHeight = 36.dp
    val segmentTabTextPaddingH = 14.dp
    // 悬浮投影（对齐聊天页工具泡等悬浮语言）
    val segmentTabElevation = 3.dp
    // 药丸底边距（手势条上方 28dp，脱离拇指遮挡区）
    val segmentTabBottomMargin = 28.dp
    // 页签页滚动容器底部避让；BottomCreateToolbar 仍用 fabClearance，两 token 分工
    val segmentTabClearance = 108.dp
    // 药丸两侧动作圆：与药丸容器同高 44dp；间距与药丸分段间距区分（8dp 呼吸更松）
    val segmentTabActionSize = 44.dp
    val segmentTabActionGap = 8.dp

    // 公共提示胶囊（AppSnackbar · 顶部居中自适应毛玻璃胶囊）：外边距 / 宽上限 / 圆角 / 图标徽标 / 长错详情弹窗
    val snackbarOuterHPadding = 16.dp
    val snackbarOuterVPadding = 10.dp
    val snackbarMaxWidth = 420.dp
    val snackbarHPadding = 14.dp
    val snackbarVPadding = 10.dp
    val snackbarContentGap = 10.dp
    val snackbarElevation = 3.dp
    val snackbarCornerRadius = 24.dp
    val snackbarGlassBorderWidth = 1.dp
    val snackbarBadgeSize = 22.dp
    val snackbarBadgeIconSize = 13.dp
    val snackbarActionHPadding = 10.dp
    val snackbarActionVPadding = 4.dp
    val snackbarDetailMaxHeight = 320.dp
    val snackbarDismissHorizontal = 72.dp
    val snackbarDismissVertical = 36.dp
}
