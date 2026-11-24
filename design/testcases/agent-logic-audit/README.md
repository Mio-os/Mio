# Agent 逻辑层审计复现

基线：`000ce03e5`（2026-11-24）。[完整报告](../../docs/Agent逻辑层协作审计.md) · [本次结果](results.json)。

17 个测试类、25 个正确行为断言，覆盖 21 组缺陷。当前生产实现下全部失败；这是故障证据，不是通过记录。测试没有 Disabled，也没有把错误现状写成期望。生产代码未修改。

## 运行

在仓库根目录使用 PowerShell：

```powershell
.\design\testcases\agent-logic-audit\Run-Audit.ps1
.\design\testcases\agent-logic-audit\Run-Audit.ps1 -Mode Baseline
```

- 默认 Repro：通过 init script 把本目录 sources 临时加入对应模块的测试源集，仅运行 suite.json 列出的测试类。当前基线应执行 25 项并以非零退出；修复后对应断言应转绿。没有向 app/core 常规源目录复制测试。
- Baseline：运行 25 个 core 模块的既有测试、app 的 di/generation 测试、chat 的四组纯逻辑测试，再执行编译和两项门禁。此模式不加入审计源集。
- 运行依赖项目已有 JDK、Android SDK 与 Gradle 缓存，命令带 --offline；本机条件不同导致未执行或初始化错误，不能当成缺陷复现。
- XML、HTML、逐例 JSONL、汇总和日志写到 out/agent-logic-audit/<时间>-<模式>/，目录按运行隔离且不入库。本次逐例失败消息另保存于 results.json。
- 本套件复用项目测试假件，随生产接口和夹具演进应同步维护。修复后可将稳定回归用例纳入对应模块常规测试，避免长期只在专项入口运行。

## 范围

使用真实生产类、可控协程调度、本地临时文件、Robolectric 非 UI 框架及本机 HTTP。模型/远端服务使用假件；QQ 状态竞态是对样例算法的确定性重现，没有直接执行 QQ JavaScript。取消桥测试没有启动真实 V8 进程；助手删除假仓库模拟生产外键级联，内核与宿主 API 为真实实现。

不操作 UI，不调用真实手机工具，不调用外部平台或付费模型。文件删除仅作用于测试临时目录；记忆内容使用公开合成测试号。

广域基线的两个失败与六个跳过单列在报告和 results.json，未混作新增缺陷。最后一次 Comfy 单例复核受本机构建目录占用阻断，未获得新的行为结论。
