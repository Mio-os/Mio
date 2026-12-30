---
trigger: always_on
description: Mio 全仓任意对话无条件成立的宪法红线、契约同步、PowerShell 5.1 语法与并发安全底线。
---

# Mio 全仓通用红线

1. **Android 生产运行嵌入式 Rust（`libmio_ffi.so`）**：严禁在 `android/api/*` 或 `android/platform/*` 复辟任何 `:core:*` 模块或通用后端工具逻辑；`android/platform/*` 仅承载 Rust 9 域 JNI 宿主机原生能力（WebView、无障碍、PRoot/Shizuku、JNI 桥）。
2. **Rust 单源裁决，前端纯投影**：所有安全裁决、权限校验、信任校验与级联状态流转 100% 留在 Rust 后端；Desktop 与 Android 仅投影后端状态/标志位并消费热失效流，严禁客户端复制安全条件、脑补乐观成功状态或猜测后端级联副作用。
3. **严禁中途偷加旁路**：编码中途遇到未预见边界，必须回退修订设计与契约，禁止在单个工具或 UI 页面内临时加 `if` 旁路兜底。
4. **机器契约同步**：任何跨端 DTO、错误码、SSE 作用域、能力词典或 SQLite 表列变更，必须同步更新 `docs/specs/` 契约文件并通过 `python tools/check_docs_and_contracts.py`。
5. **目录与敏感文件禁区**：
   - `docs/` 仅允许 `specs/`、`adr/`、`guides/`，严禁创建 `docs/superpowers/` 或复辟 `design/`；设计稿、计划与审计报告写入会话 Artifact。
   - `keystore/`、`local.properties`、`android/local.properties`、`website/.env.local`、`.env*` 与签名私钥严禁提交入库。
   - 工作区脚本/配置严禁覆盖宿主代理、TLS 证书、`PATH`/`PYTHONPATH`/`NODE_OPTIONS` 或网关环境变量。
6. **本机 Shell 环境**：Windows PowerShell 5.1——命令串接用 `;` 并检查 `$LASTEXITCODE`，禁止使用 `&&`/`||` 及 POSIX 工具（`rm -rf`、`grep`、`head`、`tail`）。
7. **长命令超时与防挂死**：构建/测试命令必设 `NotificationTimeoutSeconds`（单模块 90–120s，全量 300s）；超时且连续 >90s 无新日志进展立刻 `manage_task(kill)` 读日志/XML 查根因（强杀 Gradle 后先 `cd android; .\gradlew.bat --stop`），严禁干等。
8. **脏工作树共生与并发原子提交**：严禁触碰或回滚非本任务脏文件，**施工途中若目标文件出现非预期外部突发变更立即 `STOP IMMEDIATELY` 询问用户**；严禁 `--no-verify` 或未授权 `--force`；多轨并行或共享工作区时严禁裸 `git commit` / `git add -A`，必须按显式路径 `git add -N -- <新文件>; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; git commit --only -m "..." -- <显式清单>` 提交。
9. **独立只读复检后方可交差**：凡 Standard / Deep 级变更（含 `>3` 文件、跨模块/跨端、安全/沙箱/权限、协议/SQLite 迁移、任意 Bug 修复，或改动 `AGENTS.md`/`REVIEW.md`/`global-redlines.md`/`tools/*.py` 门禁脚本/`>3` 份文档规则技能），测试转绿后**必须派发全新无前序上下文的独立只读 `research` 子代理完成 `check-review-ask`（全量非截断生产+测试 Diff 一审及改后独立二审；Deep 级同步由独立子代理执行 `check-anti-faking`）**，再经 `check-verify` 如实汇报 4 字段复检账单；严禁作者自审冒充独立复检或仅凭自测绿灯宣称完成。
