package com.mine.minechat.core.designsystem.theme

import androidx.compose.ui.unit.dp

/**
 * 全局尺寸常量：间距 / 图标 / 头像统一从这取，禁止散落魔法数字。
 */
object Dimens {
    val spacingXs = 4.dp
    val spacingS = 8.dp
    val spacingM = 12.dp
    val spacingL = 16.dp
    val spacingXl = 24.dp

    // 独立图标尺寸（设置页条目左侧图标等）
    val iconMedium = 24.dp
    // 圆形按钮内嵌图标尺寸（主聊天页「＋」/「发送」）
    val circleButtonIconMedium = 20.dp

    val avatarSize = 48.dp
    // FAB(56dp) + 留白，防止列表最后一项被 FAB 遮挡
    val fabClearance = 88.dp

    // 页面内容距屏幕左右两侧的固定留白（对齐 MR：16dp）。
    // 全局统一：默认都用这个值；只有某个用法要不同尺寸时，才在那一处写局部值覆盖。
    val pageSideInset = 16.dp

    // 页面内容底部留白：滚动到底时最后一项与屏幕（导航条）之间留空隙（对齐 MR：8dp）。
    val pageBottomInset = 8.dp

    // ── 公共 Tag 徽章（ui/component/Tag）──
    val tagWidth = 32.dp
    val tagHeight = 12.dp
    val tagCorner = 6.dp
    // 大号档（类型标签专用：40×15 / 10sp，capsule 全圆 7.5 = 15/2）
    val tagLargeWidth = 40.dp
    val tagLargeHeight = 15.dp
    val tagLargeCorner = 7.5.dp
    // 模型行放宽档（TagSize.META：宽自适应 = 内容 + 6×2，高内容撑 = 行高 16sp + 竖 1×2，胶囊 50%；对拍 MR Tag 撑法；ModelMetaTags 专用）
    val tagMetaPaddingH = 6.dp
    val tagMetaPaddingV = 1.dp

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
    // 卡片内边距 16dp / 元素间隔 12dp / 徽标圆角 4dp + 内边距 6×2（全项目列表气泡统一标准）
    val entityCardPadding = 16.dp
    val entityCardContentGap = 12.dp
    val entityCardBadgeCorner = 4.dp
    val entityCardBadgePaddingH = 6.dp
    val entityCardBadgePaddingV = 2.dp

    // ── 公共 BottomCreateToolbar（ui/component/BottomCreateToolbar）──
    // 底部悬浮「创建」胶囊按钮：高度 / 投影 / 水平内边距（对齐 MR BottomCreateToolbar）
    val createToolbarHeight = 56.dp
    val createToolbarElevation = 3.dp
    val createToolbarContentPadding = 20.dp

    // ── 公共编辑表单（ui/component/EditorFields · 对齐 MR EntryLineField/RegexTextField 系）──
    val editorFieldCorner = 12.dp
    val editorFieldPaddingH = 14.dp
    val editorFieldPaddingV = 12.dp

    // ── 公共值胶囊（component/ValuePill · 设置类行尾「当前值」）──
    // 32dp 高 + 12dp 左右内衬 = 全圆角小气泡（助手模型配置页、偏好外观页、全局配置页三处同口径）
    val valuePillHeight = 32.dp
    val valuePillPaddingH = 12.dp

    // ── 公共紧凑输入框（component/CompactTextField · 档位行/表格化多框场景）──
    // 36dp 高、8dp 圆角、左右 10dp 内衬：与 M3 OutlinedTextField（56dp + 常驻浮动 label）明确分家，
    // 一行并排两个框时整行约 52dp（含行 8dp 上下内衬），两处档位表统一到此口径
    val compactFieldCorner = 8.dp
    val compactFieldMinHeight = 36.dp
    val compactFieldPaddingH = 10.dp

    // ── 公共光标跟随输入框（ui/component/CursorFollowTextField · 多行输入标准框）──
    // 框内文本区边距估值：OutlinedTextField 左右各 16dp；label 浮起时文本区顶部约 24dp
    val cursorFieldTextHPadding = 16.dp
    val cursorFieldTextTopInset = 24.dp
    // 光标行底安全边距（兜底顶部估值误差，宁可多滚一行）
    val cursorFieldBottomMargin = 24.dp
    // 默认圆角（对齐角色卡 CardField 原视觉 14dp）
    val cursorFieldCorner = 14.dp

    // ── 公共分段页签条──
    // 容器高 = segmentTabHeight + innerPadding×2 = 44 → corner 22 即全圆药丸
    val segmentTabCorner = 22.dp
    val segmentTabInnerPadding = 4.dp
    val segmentTabGap = 4.dp
    // 选中段高 36 → corner 18 即药丸
    val segmentTabButtonCorner = 18.dp
    // 分段高度 36（容器 44dp = iOS HIG 44pt 触控甜区；历史：40 通栏被用户判「太大」、
    // 32 悬浮被判视觉过瘦）+ 分段文字水平内衬
    val segmentTabHeight = 36.dp
    val segmentTabTextPaddingH = 14.dp
    // 悬浮投影（对齐聊天页工具泡/世界书悬浮添加按钮的悬浮语言）
    val segmentTabElevation = 3.dp
    // 药丸底边距（手势条上方；人因学：12dp 被用户判「太低」——贴底无悬浮感
    // 且落拇指遮挡区/周边视野边缘，28dp 让药丸中心升至距屏底 ~9%，脱离拇指遮挡、
    // 进入自然下视范围）
    val segmentTabBottomMargin = 28.dp
    // 页签页滚动容器底部避让 = 药丸顶边(nav~24+28+44≈96) + 12 呼吸；
    // 世界书详情悬浮「添加条目」按钮（BottomCreateToolbar）仍用 fabClearance，两 token 分工
    val segmentTabClearance = 108.dp
    // 药丸两侧动作圆：与药丸容器同高 44dp；间距与药丸分段间距区分（8dp 呼吸更松）
    val segmentTabActionSize = 44.dp
    val segmentTabActionGap = 8.dp

    // ── 公共提示条（component/AppSnackbar · 替代 M3 SnackbarHost，满宽横条左对齐）──
    // 悬浮外边距 / 总宽上限 / 文本内边距（对齐 M3 内部量值；文字右侧预留关闭钮区：8 边距 + 20 钮 + 8 间隙）；
    // 语义双色（绿/红）恒 MineSolid 配方，投影恒生效（玻璃线已退出 snackbar，方案 D7）；
    // 圆角 12dp 与玻璃卡家族对齐；右上角圆叉（对拍 Sonner showCloseButton：20dp 圆 + 1dp 同系描边 + 12dp X）
    val snackbarOuterMargin = 12.dp
    val snackbarMaxWidth = 600.dp
    val snackbarTextHPadding = 16.dp
    val snackbarTextEndReserve = 36.dp
    val snackbarTextVPadding = 14.dp
    val snackbarElevation = 3.dp
    val snackbarCornerRadius = 12.dp
    val snackbarGlassBorderWidth = 1.dp
    val snackbarCloseSize = 20.dp
    val snackbarCloseIconSize = 12.dp
    val snackbarCloseTopPadding = 8.dp
    val snackbarCloseEndPadding = 8.dp
    // ── 折叠 / 详情 / 固定（2026-10-31）──
    // 展开态封顶 ≈10 行 bodyLarge 后内部滚动（再高会盖住半个屏幕）；footer 右对齐「详情 / 收起」，
    // 与正文共用左右内边距（右侧让出叉号列），底边 10dp 呼吸；动作文字自带 8/6dp 内边距当点击热区
    val snackbarExpandedMaxHeight = 240.dp
    val snackbarFooterBottomPadding = 10.dp
    val snackbarFooterGap = 8.dp
    val snackbarFooterActionHPadding = 8.dp
    val snackbarFooterActionVPadding = 6.dp
}
