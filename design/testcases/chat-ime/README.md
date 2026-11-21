# 聊天侧栏打开后，恢复前台时再次弹键盘

在仓库根目录运行本地 Compose 复现。Gradle 单独装入这组用于重放原行为的用例。

```powershell
.\gradlew.bat --offline -I design/testcases/chat-ime/replay.init.gradle :feature:chat:testDebugUnitTest --tests '*DrawerImeResumeTest'
```

## 复现结果

Robolectric API 36，手机触控模式。用例装配聊天页的 `ComposerBar`、助手切换器和含一条会话的列表。抽屉使用项目依赖中的 Material 3 `ModalNavigationDrawer`，打开时按 `ChatScreen` 的原行为调用一次 `keyboard.hide()`。输入框先取得焦点，抽屉开稳后仍可通过 Compose 宿主创建 `InputConnection`，编辑器类型为 `0x28001`。[聊天页收键盘入口](../../../feature/chat/src/main/java/com/mine/minechat/feature/chat/ChatScreen.kt) · [本地测试](DrawerImeResumeTest.kt)

同一个测试 Activity 经历停止和恢复。分别在立即返回和虚拟时钟前进 107 秒后，读取实际宿主的编辑器状态，交给 Android 16 的 `ImeVisibilityStateComputer.computeState`。对每次返回分别传入两种窗口标记。窗口采用主 Activity 的 `adjustResize`，键盘已收起，窗口管理器在此实验中报告没有可恢复的键盘快照。[窗口配置](../../../app/src/main/AndroidManifest.xml) · [系统策略调用](Android36ImePolicy.kt) · [Android 16 策略源码](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-16.0.0_r1/services/core/java/com/android/server/inputmethod/ImeVisibilityStateComputer.java#L494-L504)

| 开屉后的操作 | 后台虚拟停留 | 返回时能建立输入连接 | 普通窗口恢复 | 带 `IS_FORWARD_NAVIGATION` 恢复 |
|---|---:|---|---|---|
| 保留编辑焦点 | 0 秒 | 能 | 无显示请求 | `SHOW_AUTO_EDITOR_FORWARD_NAV` |
| 保留编辑焦点 | 107 秒 | 能 | 无显示请求 | `SHOW_AUTO_EDITOR_FORWARD_NAV` |
| 清除编辑焦点再退后台（对照） | 107 秒 | 不能 | `HIDE_UNSPECIFIED_WINDOW` | `HIDE_UNSPECIFIED_WINDOW` |

两种停留时长下，开屉的隐藏请求都只发出一次。重新显示的判定来自系统恢复窗口时看到的活跃编辑器和前向导航标记。测试显式切换这个标记，覆盖的是系统判定及其输入条件。它没有模拟桌面何时设置标记，也不测量输入法画面。

## 同机历史记录

2026-11-19，Android 16 真机的现存日志记录到下列顺序。时间为设备本地时间。

| 时间 | 事件 |
|---|---|
| 23:14:32.257 | MineChat 窗口收到 `HIDE_SOFT_INPUT`。 |
| 23:14:35.847 | `MainActivity.onStop`。 |
| 23:16:23.054 ～ 23:16:23.058 | 同一 PID、同一 Activity 实例依次收到 `onRestart`、`onResume`，距停止约 107 秒。 |
| 23:16:23.154 | 窗口获得焦点，输入类型为 `0x28001`，窗口标记含 `ADJUST_RESIZE` 和 `IS_FORWARD_NAVIGATION`。系统发起 `SHOW_AUTO_EDITOR_FORWARD_NAV`。 |
| 23:16:23.158 起 | 上一条 tracker 记录在可见性更新阶段标记失败，随后同一窗口的系统显示记录标记成功，耗时 391 毫秒。窗口历史在 23:16:23.161 记有 `SHOW_SOFT_INPUT`。 |

设备记录没有抽屉开闭事件，也没有可匹配到上述样本的、同一安装版本的立即返回键盘记录。因而能对上长间隔样本的系统路径，无法据此给出后台时长阈值。复核两个事件源可用 `adb shell dumpsys input_method` 和 `adb logcat -b events -d -v time -s wm_on_stop_called wm_on_restart_called wm_on_resume_called`。两处历史都会滚动覆盖。

同机人工对照时，先在聊天输入框唤起键盘，再开侧栏让键盘收起，保持侧栏打开。从桌面用同一入口分别立即返回和稍后返回。记录退后台、回前台的时间，以及回前台后键盘是否自行出现，便于对齐窗口事件。
