# Agent 逻辑层审计与修复回归

2026-11-25：复审 9 组问题已修复。[当前报告](../../docs/Agent逻辑层修复复审.md) · [修复证据](repair-20261125.json)。

当前专项 **43 个 JVM 用例和 2 个 QQ 源码 Node 用例全部通过**。广域逻辑回归 **2704 项：2698 通过、0 失败、6 跳过**；app 编译、行数硬门和 Agent 边界门禁通过。

## 运行

在仓库根目录使用 PowerShell：

```powershell
.\design\testcases\agent-logic-audit\Run-Audit.ps1
.\design\testcases\agent-logic-audit\Run-Audit.ps1 -Mode Baseline
```

- Repro：按 suite.json 临时注入测试源集，执行 JVM 专项和当前 QQ main.js；正确行为断言均应通过。
- Baseline：不注入专项源集，运行 25 个 core 模块、app 的 di/generation、chat 四组非 UI 逻辑测试，再编译并执行行数和 Agent 边界门禁。新增默认回归包含预算/存储、HTTP、MCP、Comfy 和四协议工具终态。
- 需要已有 JDK、Android SDK、Gradle 缓存和 Node。Gradle 使用 --offline；编译或环境失败不算行为验证通过。
- XML、HTML、逐例 JSONL 和日志写入 out/agent-logic-audit/各次运行目录；可提交证据汇总保存在本目录。

## 范围与历史

真实生产类配合受控协程、本机 HTTP/TCP、临时文件和非 UI Robolectric；模型及部分仓库/平台端口使用假件。QQ 在 Node vm 中直接执行当前源码，poll/event 只共享序列化 KV。

未操作 UI、真机能力或外部付费服务。6 项 workenv 符号链接用例因 Windows 条件跳过，9 个既有 Screen 软上限提示保留。

修复前证据：[reaudit-20261125.json](reaudit-20261125.json)，当时 36 个 JVM 用例为 26 通过、10 失败，归为 9 组问题。首轮 [results.json](results.json) 保留原 25 项失败证据；旧 QQ 算法模拟已替换为执行当前源码，没有把旧模拟误判为当前生产缺陷。
