# Mio Agent Inspector（静态全仓体检 + 离线 JSONL X 光回放器）

零运行时开销的开发/排障工作台，不进 APK、不碰生产热路径。

## 使用方式

1. 在仓库根目录执行静态全仓扫描并生成单文件离线网页：
   ```powershell
   python design/testcases/agent-inspector/scan_mio_wiring.py
   ```
2. 用电脑浏览器直接打开生成的 `design/testcases/out/mio-agent-inspector.html`：
   - **静态全仓体检**：查看「执行入口 × 核心能力接线矩阵」与 5 类静默逻辑缺陷清单（孤儿枚举/0 调用钩子、返回值丢弃/空载荷、生产 `runBlocking`、`suspend` 内 `runCatching` 吞取消风险、无界循环/绕过 `ToolDispatcher`）。
   - **JSONL X 光回放器**：拖入任意 Mio `filesDir/session-log/<sid>.jsonl`（支持多分段自动按 `seq` 合并），自动展开 `Run → Turn → Step → Hook / Tool` 时间线并亮红灯提示孤儿工具调用、未闭合回合、Doom-Loop 重复调用、慢钩子/钩子失败与大输出落盘。
