package com.mine.minechat.core.model

/**
 * 「顶栏布局」二选一（对应设置·布局·主页面分区「顶栏布局」项）：
 *  - [Simple]：简洁——去掉标题与副标题，左右各一个**带底盘**的圆按钮（底盘与输入框同配方：
 *    描边 + 跟随「毛玻璃效果」开关起毛），整条顶栏**悬浮**在消息之上不占布局高度，
 *    消息从它下面穿过（与底部输入框同一种悬浮语言）。默认值。
 *  - [Normal]：普通——现行形态，`CenterAlignedTopAppBar`：左菜单 / 中会话标题 + 副标题 / 右新建，
 *    占布局高度、无底盘、无毛玻璃。
 */
enum class ChatHeaderStyle { Simple, Normal }
