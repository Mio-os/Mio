# feature/AGENTS.md — Android Compose 功能模块规约

> 本目录承载 Android Compose 各业务功能页（`feature/*`），与桌面端共享全平台能力共集。

## 验证命令（改完必跑）

```powershell
./gradlew :app:compileDebugKotlin lineGate architectureBoundaryGate popoverGate
./gradlew :feature:chat:testDebugUnitTest :feature:tools:testDebugUnitTest :feature:regex:testDebugUnitTest
python tools/ast_gate.py
```

## 硬红线

1. **严格单向依赖**：`feature/*` 之间**严禁互相依赖**，且严禁反向依赖 `:app`；公共组件与主题仅从 `:client:designsystem` 导入，业务状态仅依赖 `:core:*` 接口。
2. **能力双表分离与无业务别名拷贝**：界面模块显隐只读后端 `/api/v1/info` 的 `nodeCapabilities`；高危插件风险、工具审批摘要等结构化判定直接渲染后端/域层输出（如 `staged.risk`），严禁在 UI 层另抄后端别名表或正则规则。
3. **ViewModel 抗崩溃与防死等 `combine`**：
   - 所有 `viewModelScope.launch` 读写仓库/网络协程必须统一 `try/catch`（重抛 `CancellationException` + `MineLog.w` + Snackbar 反馈），绝不让后端 HTTP 400/500 未捕获 `RemoteApiException` 崩退 App；
   - `combine(...)` 合并远端仓库流时，任何非致命辅流必须带 `.catch` / `.onStart` 初值兜底，严禁一条辅流失败把整页卡死在冷白骨架屏。
4. **弹窗表面与视觉一致**：`feature/**/*Dialog*.kt` 严禁使用 `surfaceContainerLowest`（暗色模式黑洞，由 AST 与 `hygieneGate` 机械封禁），内嵌容器一律使用 `AppDialogInsetSurface`；表单新建态先走未落库草稿，非法输入拦截保存并提供「放弃」出口。
5. **行数门禁**：生产 `.kt` ≤ **600 行**（`*Screen.kt` 250 行提醒、普通 `.kt` 400 行提醒），测试 ≤ 800 行；遵循 `docs/guides/ui-rules.md` 与 `popoverGate`。
