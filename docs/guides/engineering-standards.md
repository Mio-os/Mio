# 开发与测试质量标准

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：全仓开发原则、测试分层、Git 本地门禁与工作区技能配合

本手册说明 Mio 日常开发中的代码质量底线与自动化校验体系。具体任务步骤已封装进 `.agents/skills/` 下的按需技能（`mio-ui`、`mio-contract`、`mio-tool`、`mio-bugfix`、`mio-release`），由根 [AGENTS.md](../../AGENTS.md) 路由触发。

---

## 1. 核心编码原则

1. **靠类型与脚本防错，不靠口头提醒**：容易重犯的跨端漂移、吞错、尺寸裸写，优先收口到编译器类型检查、静态门禁或真实边界测试，不在文档里堆砌空洞警告。
2. **跨端数据单源定义**：节点能力、SSE 失效域、错误码、线协议枚举、运行限值、核心 DTO 字段与 SQLite 表/列定义，统一以 [contracts.json](../specs/contracts.json) 和 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 为基准，改动流程见 [mio-contract](../../.agents/skills/mio-contract/SKILL.md)。
3. **在边界一次性解析**：外部 JSON、数据库行、工具入参和 HTTP 响应在最外层解析为强类型并完成归一化（如剥离历史 `null`、校验 URL 与路径边界），核心业务逻辑不四处散落无类型的 `Value` / `Map` 动态取值。
4. **错误必须有出口**：不用空 `catch {}`、缺 `.onFailure` 的 `runCatching.onSuccess` 或 `.stderr(Stdio::null())` 掩盖异常；确属尽力而为的清理逻辑需明确注释 `// best-effort: <原因>`。
5. **三补丁止损**：同一个问题连打 3 次局部补丁仍未解决时，停止在调用点加特判，直接回到公共底座重设计并排查全仓同类代码。
6. **保持简单直接，不替用户瞎操心**：用户清楚自己连接的节点与操作意图。除非涉及真正的鉴权、沙箱与数据防丢边界，不要以“怕用户搞混 / 以后可能扩展”为由隐藏可用功能、阉割选项或引入多余抽象层。

---

## 2. 四层测试与门禁体系

| 层级 | 检查内容 | 执行入口 |
|---|---|---|
| **L1 静态与契约门禁** | 文档链接与技能校验、三端契约与 SQLite 列定义比对、19 条 `hygieneGate`、文件行数上限、Android `popoverGate`/`dimensGate`、Desktop 23 项架构门禁 | [check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) · [hygiene_gate.py](../../tools/hygiene_gate.py) · [check-gates.mjs](../../desktop/scripts/check-gates.mjs) |
| **L2 单元测试与属性测试** | 业务逻辑单测，以及对路径边界、配置 `null` 归一化、上下文压缩/外置等底座的随机脏输入测试 | `core-rs/crates/*` · `core/*/src/test/` · `desktop/tests/` |
| **L3 数据库黄金快照** | 对运行期真实 `PRAGMA table_info` 校验 SQLite 表名、列名、类型、`notnull` 与主键，以及旧版本库幂等迁移 | [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) · `core-rs/crates/mio-db/` |
| **L4 零 Mock 真实进程互测** | 拉起本机最新编译的 `mio-server-rs` 真进程，验证 Kotlin 客户端严格解码、Desktop Sidecar 读写、子代理权限继承与 Chrome CDP | [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) · [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts) · [real_chrome_cdp_e2e.rs](../../core-rs/crates/mio-server/tests/real_chrome_cdp_e2e.rs) |

> 跨语言序列化、数据库迁移、外部进程拉起与打包产物，必须有真实进程边界测试覆盖，不能只靠 Mock 自测。

---

## 3. Bug 修复与经验沉淀标准

完整操作步骤见 [mio-bugfix](../../.agents/skills/mio-bugfix/SKILL.md)，核心验收标准四条：
1. **先有必红复现测试**（修前红、修后绿）；
2. **修底座并清零全仓同类写法**；
3. **能用脚本拦的坏模式直接加门禁**，并在 [test_gates.py](../../tools/test_gates.py) 补正例与反例测试；
4. **运行期隐性陷阱精简归入 [pitfalls.md](pitfalls.md)**，操作流程缺口补入对应 `SKILL.md`（默认自动落盘，不反问用户）。

---

## 4. 本地 Git `pre-commit` 与打包检查

- 钩子文件位于 [tools/git-hooks/pre-commit](../../tools/git-hooks/pre-commit)，首次克隆后运行 `python tools/install_git_hooks.py` 启用。
- 每次 `git commit` 自动执行：
  1. 拦截敏感与缓存文件（`keystore/`、`.env*`、`local.properties`、`__pycache__/`、`*.pyc`、`*.tsbuildinfo`）；
  2. 检查暂存代码文件行数上限（生产 `.kt`/`.ts`/`.tsx`/`.css` ≤ 600，生产 `.rs` ≤ 800，达 85% 提前提示）并自动修剪超 10 GB 的 Rust `target/debug` 缓存；
  3. 运行 `python tools/check_docs_and_contracts.py`；
  4. 改动 `tools/` 时自动跑 `tools/test_gates.py`；改动 `desktop/src/` 时自动跑 `node desktop/scripts/check-gates.mjs`。
- 改动 `core-rs/` 后打包桌面便携版（[build-portable.ps1](../../desktop/scripts/build-portable.ps1)）或 Android `libmio_ffi.so`（[build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1)）时，脚本会自动核对并写入当前 Git Commit 戳，防止误打旧二进制。
