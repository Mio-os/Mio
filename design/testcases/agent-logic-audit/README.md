# Agent 逻辑层审计与修复复审

当前基线：`ce8bbc1a6`（2026-11-25）。[复审报告](../../docs/Agent逻辑层修复复审.md) · [当前证据](reaudit-20261125.json)。

当前专项为 **36 个 JVM 用例和 2 个执行 QQ 源码的 Node 用例**。JVM 26 通过、10 个正确行为断言失败，对应 9 组遗漏/回归；Node 2 项通过。生产实现未修改。

首轮 25 项失败证据保留在 [results.json](results.json) 和 [首轮报告](../../docs/Agent逻辑层协作审计.md)。原样复跑中，24 个生产实现用例通过；旧 QQ 模拟硬编码了退役算法，本轮替换为执行当前 main.js，未改其他原用例的期望。

## 运行

在仓库根目录使用 PowerShell：

```powershell
.\design\testcases\agent-logic-audit\Run-Audit.ps1
.\design\testcases\agent-logic-audit\Run-Audit.ps1 -Mode Baseline
```

- Repro：按 suite.json 临时注入测试源集，运行 JVM 专项，再执行 QQ 源码测试。当前基线因断言失败以非零退出，修复后对应断言应转绿。
- Baseline：不注入审计源集，运行 25 个 core 模块、app 的 di/generation、chat 四组非 UI 逻辑测试，再编译并执行行数/Agent 边界门禁。
- 需要已有 JDK、Android SDK、Gradle 缓存及 Node。Gradle 带 --offline；环境或编译失败不算行为复现。
- XML、HTML、逐例 JSONL、汇总与日志写到 out/agent-logic-audit/<时间>-<模式>/，每轮独立且不入库。
- 不向 app/core 常规目录复制测试。接口/夹具变化时需同步维护；修复后可将稳定用例纳入模块常规测试。

## 范围

真实生产类配合可控协程、本机 HTTP、临时文件和非 UI Robolectric；模型及部分仓库/平台端口为假件。QQ 从当前 main.js 加载到独立 Node vm，poll/event 仅共享序列化 KV，不启动页面或真实网络。

不操作 UI，不调用手机工具或外部付费模型。删除仅限临时目录，记忆内容为公开合成测试号。媒体删除用例使用真实生成/读图工具，媒体端口模拟源码确认的共享原件所有权语义。

本轮广域基线 2668 项：2662 通过、0 失败、6 个 workenv 符号链接用例因 Windows 条件跳过。逐模块与逐例结果见当前证据。
