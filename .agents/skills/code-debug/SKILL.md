---
name: code-debug
description: 在 Mio 中遇到任何 Bug、测试失败、安全绕过、竞态异常或非预期运行时行为时，于提出修复方案之前使用。
---

# Mio 系统性根因调试

**铁律：没有查清根本原因之前，严禁提出或尝试任何修复方案。** 随机试错只会掩盖症状并把代码越改越脆。

## 一、四阶段排障流程

1. **第一阶段：根因调查（动代码前必做）**
   - 一字不漏读完完整报错、异常栈、行号与前后日志；
   - **挂起命令先强杀取证**：遵守 [global-redlines.md](../../rules/global-redlines.md) #7，超时且 >90s 无新日志进展立刻 `manage_task(kill)` 读日志/测试 XML（强杀 Gradle 后先 `.\gradlew.bat --stop`），绝不干等；
   - 核查 `git status`/`git diff` 与最近提交，稳定复现并在 Mio 三端跨层边界加诊断探针锁定故障层：
     - **Rust 核心**：`mio-server` 路由 → `mio-kernel` Runner / Hooks / 策略 → `mio-tools` 路径与工具 → `mio-db` / `mio-knowledge`（SQLite 三库）；
     - **Android 链路**：Compose UI / ViewModel → `android/api/remote`（HTTP + SSE）→ `android/platform/rustcore` `AndroidRustHostBridge` JNI → `libmio_ffi.so` / PRoot；
     - **Desktop 链路**：React UI / Store → `MioBackendClient` → Tauri Sidecar / `mio-server`。
   - 报错爆发在深层函数或出现测试污染时，按 [references/root-cause-tracing.md](references/root-cause-tracing.md) 倒推源头。
   - **Flaky 偶发与 CI 失败专项**（完整绑核复现、CI 日志直读 10 大陷阱与本地对齐步骤见 [references/flaky-and-ci-triage.md](references/flaky-and-ci-triage.md)）：
     - **CPU 饥饿稳定复现**：Windows PowerShell 绑核 `(Get-Process -Id $PID).ProcessorAffinity = 3`（Linux 用 `taskset -c 0-1`），配 `--retries 0 --runs 30 --concurrency 1` 并汇报**原始 `X of Y` 分母**（禁仅报百分比）；回归定位用 Fail-Closed `git bisect`（构建/环境失败返回 `exit 125` 跳过，严禁误标 good/bad）。
     - **CI 分诊优先级**：严格按 **`Build > Lint > Types > Tests`** 自顶向下清障，先修编译与静态检查级联错误，避免追假测试噪音（核查环境变量缺失、工作目录、路径大小写、缓存污染、并行锁争用等 CI 常见坑）。
2. **第二阶段：模式对照（按需查对应端 Rules）**
   - 找仓库内跑通的同类正确实现通读对照，并核查涉及端平台地雷：[rust-core.md](../../rules/rust-core.md) · [android-ui.md](../../rules/android-ui.md) · [android-testing.md](../../rules/android-testing.md) · [desktop-ui.md](../../rules/desktop-ui.md)。
3. **第三阶段：单变量假设验证**
   - 写清可证伪假设（“我认为根因是 X，因为观测到 Y”），每次只动一个变量；证伪立刻回滚，不叠试错补丁。
4. **第四阶段：根因修复与纵深防御**
   - 按 **`code-tdd`** 先固化稳定变红的真入口复现测试，再一次性修根因并扫查全仓同类旁路；
   - 涉及高危安全/越权路径时读 [references/defense-in-depth.md](references/defense-in-depth.md)；涉及异步/偶发时序失败时读 [references/condition-based-waiting.md](references/condition-based-waiting.md)；
   - 实跑转绿无回归后，所有 Bug 修复（均按 Standard / Deep 定级）**必须交棒 `check-review-ask` 完成独立只读复检**，再交棒 **`check-verify`**。

## 二、3 次修复失败熔断红线

<HARD-GATE>
**连续 3 次尝试修复同一缺陷仍未解决时，立刻停手！**
- 顶层会话：停止打第 4 个补丁，向用户摊开已验证证据，讨论底层假设或架构级重构；
- 子代理：立刻停止试错并回报 `BLOCKED`（附堆栈、已排假设与断点），严禁在单一报错上消耗几十步盲改。
</HARD-GATE>

## 三、红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “先快速改一下试试 / 顺手把三处可疑点一起改了” | 多变量试探掩盖根因，先完成调查与单变量验证。 |
| “测试卡住没输出，再多等会儿说不定能跑完” | >90s 无新进展多为主线程死锁或僵死 Daemon，立刻 `manage_task(kill)` 读 XML/日志。 |
| “报错点加个空值判断吞掉 / 加 `sleep(500)` 就过了” | 掩盖坏数据与固定等待均属假绿灯，必须倒推源头并改条件等待。 |
| “再试第 4 种改法肯定行” | 3 次失败触发硬熔断，立刻停下质疑底层假设或回报 `BLOCKED`。 |
