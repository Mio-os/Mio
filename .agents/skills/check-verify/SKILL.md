---
name: check-verify
description: 在准备宣称工作已完成、Bug 已修复、测试已通过，或准备 git commit / 合并分支之前使用。
---

# Mio 交付前无缓存实跑验证

**铁律：没有在当前代码树刚刚跑出完整验证证据之前，严禁做出任何“已完成 / 已修复 / 全通过”的断言。**

证据永远先于断言；任何“应该没问题”“刚才跑过”“看起来对了”一律视为未验证。

## 一、五步取证门

发出任何完成声明或提交代码前，按顺序做完 5 步：
1. **识别命令**：明确本次改动波及的所有模块、契约与门禁对应哪些完整命令；
2. **全新无缓存执行**：在当前最终代码树上完整运行（**严禁**采信 Gradle `UP-TO-DATE`、上一次改代码前的旧日志或只跑单个子用例代替全套验证）；
3. **通读完整输出（含 `[ACTIVE_DEBT]`）**：核对真实退出码（`0`）、测试套件数、通过数、失败数、跳过数、警告数，以及门禁 stdout 打印的任何 `[ACTIVE_DEBT]` 存量欠债行（若目标为“全量清零”，必须加跑 `python tools/style_socket_gate.py --zero-debt` 等终验零欠债开关）；
4. **基于实测作结论**：严格区分「实现完成」「验证通过」「零欠债归零」「交付关闭」——若有任何失败、编译警告、未获批的 `[ACTIVE_DEBT]` 或被跳过的重要用例，如实报告事实并停下来修，绝不粉饰；
5. **精确汇报证据**：在交付说明中写明实际执行的命令、退出码、精确计数与残留 `[ACTIVE_DEBT]` 计数（若为 0 则显式注明）。

## 二、Mio 全端无缓存验证命令表（Windows PowerShell 5.1）

按本次改动实际涉及的端，逐项跑齐对应命令：

| 涉及范围 | 必跑无缓存命令 | 验收硬标准 |
|---|---|---|
| **全仓通用（必跑）** | `python tools/check_docs_and_contracts.py` | 退出码 `0`（`docGate` / `contractGate` / `hygieneGate` 全绿） |
| **改动 `tools/` 或门禁/规则** | `python tools/test_gates.py`（已内置聚合 `test_doc_gate.py`；单独快测可用 `python tools/test_doc_gate.py`） | 全部 `OK`，退出码 `0` |
| **Rust 核心（`core/`）** | `cd core; cargo test --workspace` 与 `cd core; cargo clippy --workspace --all-targets -- -D warnings` | 0 failed、0 warnings，退出码 `0` |
| **Desktop / Web（`desktop/`）** | `cd desktop; pnpm.cmd check; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build` | 类型/单测/构建全过，退出码 `0` |
| **Tauri 原生壳（`desktop/src-tauri/`）** | `cd desktop\src-tauri; cargo test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; cargo clippy --all-targets -- -D warnings` | 0 failed、0 warnings，退出码 `0` |
| **Android（`android/`：`app/` `api/` `feature/` `client/` `platform/`）** | `cd android; .\gradlew.bat :app:compileDebugKotlin <受影响模块测试 --rerun> lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate --console=plain` | **每个受影响测试任务后必单独附 `--rerun`**（`--rerun` 仅作用于紧邻前一个任务；5 大门禁无增量缓存默认全量执行）；0 failures、0 errors，5 大门禁全绿 |
| **官网（`website/`）** | `cd website; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build` | 全部通过，退出码 `0` |

## 三、红旗警报——冒出以下念头立刻停止

| 借口念头 | 真实情况 |
|---|---|
| “刚才没改代码前跑过绿了，不用再跑” | 只要又改过哪怕 1 行，旧日志立即作废，必须重跑。 |
| “Gradle 显示 `UP-TO-DATE` 就说明通过了” | `UP-TO-DATE` 代表根本没重跑，必须为每个受影响测试任务单独加 `--rerun`。 |
| “只改了文档/配置/注释，不用跑 `check_docs_and_contracts.py`” | 断链、frontmatter 与行数上限恰恰靠 `docGate` 拦，必须实跑。 |
| “这个失败是老问题/偶发，先不管” | 未查证根因前禁止把失败归咎为偶发，必须按 `code-debug` 核实或如实暴露。 |
| “`pnpm.cmd check` 过了就不用 `pnpm.cmd build`” | 构建打包能暴露 Vite 配置与打包期错误，修改前端时两项均须跑过。 |
