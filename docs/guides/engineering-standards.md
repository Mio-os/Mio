# 标准开发与质量工程手册（Engineering Standards Playbook）

> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：全仓（Rust / Android / Desktop / Web）

本手册是 Mio 跨会话、跨端开发与防细节回归的**永久执行标准**，吸收行业工程实践（Google SRE / Stripe Contract-First / Jane Street 类型防呆 / OpenAI *Harness Engineering*），将“避免低级错误”从**靠人/AI 记忆**升级为**编译期 + 机械门禁 + 真边界测试**三道物理防线。

---

## 1. 第一性工程铁律（Poka-Yoke 物理防呆）

1. **凡靠“下次注意”防的错，必然复发**：任何跨端漂移、静默吞错、漏传参数、空值崩溃，都必须落成**类型约束、静态门禁或真边界自动化测试**，绝不只靠口头约定或长篇注释提醒。
2. **真相只存一处（SSOT）**：节点能力、SSE 作用域、错误码、线协议枚举、Agent 核心限值、核心 DTO 字段与 SQLite 表/列定义，一律以 [docs/specs/contracts.json](../specs/contracts.json) 与 [docs/specs/sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 为机器唯一真相源，由 `contractGate` 机械锁死。
3. **入口解析，核心强类型（Parse, Don't Validate）**：外部 JSON、数据库行、工具入参、HTTP 响应必须在**最外层边界**一次性解析为严格类型并完成归一化（如剥离 `null`、校验路径越界），核心逻辑中禁止四处散落裸 `Value` / `Map<String, Any?>` 动态取值。
4. **绝不静默吞错**：宁可显式返回错误、打诊断日志或展示明确空/失败态，绝不用空 `catch {}`、`runCatching.onSuccess`（缺 `.onFailure`）或 `.stderr(Stdio::null())` 掩盖故障、把小错误拖成永久骨架屏或 100 秒盲等。
5. **同问题连打 3 补丁未根治即作废重设计**：发现根因在底座（如流封装、协议解码、进程封装）时直修底座并扫全仓同类，绝不在表层打补丁。
6. **禁止过度设计与保姆式替用户瞎操心（YAGNI & 不越俎代庖）**：用户清楚自己在连哪个节点、要做什么操作——严禁以“怕用户混淆 / 以防万一 / 未来扩展”为由自作聪明隐藏可用入口、强行禁用或擅自替用户拍板，也严禁在需求明确可直解时臆造重型中间层、远程串流或多余策略开关；除真正的安全边界（鉴权/SSRF/路径穿越/防清库）与数据正确性守卫外，一切保持直接、透明，把选择权留给用户。

---

## 2. 跨端改动标准作业流（SOP）

### 2.1 改协议 / DTO / 能力 / 限值 / SQLite Schema（必须 4 步闭环）
1. **先改机器契约与权威文档**：同步更新 [docs/specs/contracts.json](../specs/contracts.json)（及必要的 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)、[api-and-protocol.md](../specs/api-and-protocol.md)、[agent-limits.md](../specs/agent-limits.md)）；
2. **同步更新三端实现**：Rust（`core-rs`）+ Kotlin（`core/model` / `core/server-api` / `core/remote`）+ Desktop（`desktop/src/api/`）；涉及 SQLite Schema 变更必须写正式幂等 `Migration` + 迁移单测，**严禁静默清库**；
3. **先跑零 Mock 跨端真载荷测试**：更新并运行 [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) 与 [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts)，必须同时覆盖**正常态、空库冷启态、解绑 `null` 态、错误信封态**；
4. **若改动 Rust 生产代码**：发包或交付前必须同步重编最新 `mio-server-rs` 与 16KB 对齐 Release [libmio_ffi.so](../../platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so)，杜绝测旧包/打旧包。

### 2.2 新增或修改 Agent 工具（Rust 真核）
1. **入参强类型化与四件套防呆**：入参结构体必须加 `#[serde(deny_unknown_fields)]`、可选字段使用 `Option<T>` 宽容显式 `null`，正整数可选参数统一走 `opt_positive_usize()`（`<= 0` 视同 `None`），并必须通过「LLM 脏入参四件套」（省略、全 `null`、`0`/空串、未知探测字段）契约测试；
2. **统一入场膜与活性超时**：严禁在单个工具里私自写小截断或拍脑袋总超时，统一遵循 [agent-limits.md](../specs/agent-limits.md)（32K 外置、尾多头少、Shell 30s 无缝转后台）；
3. **子进程诊断与资源 RAII 守卫**：任何外部子进程（Chrome CDP、MCP Stdio、PRoot、Hook、沙箱命令）禁止 `.stderr(Stdio::null())`，必须捕获有界尾部 `stderr` 并在非零退出或超时时附入报错；并发槽位/租约类成对资源一律采用 RAII `Drop` 守卫自动回滚。

### 2.3 新增或修改 Android ViewModel / 桌面端 Store
1. **防死等 `combine`**：Android `ViewModel` 使用 `combine(...)` 合并远端仓库流时，任何非致命辅流（如容器状态、正则分组、统计）必须带初值或降级兜底，严禁一条辅流 404/501/异常拖死整页卡在冷白骨架；
2. **所有错误有出口**：`runCatching { ... }.onSuccess { ... }` 必须配套 `.onFailure { MineLog.w(...) }` 或用户可见反馈；确属尽力而为跳过损坏单条记录的，必须显式写明 `// best-effort: <原因>`；
3. **按 `nodeId` 严格隔离**：除 L0 纯内容哈希缓存外，所有状态、缓存、SWR、SSE 订阅均随 `nodeId` 物理隔离并在切节点时清零。

---

## 3. 测试金字塔与零 Mock 边界规范

| 层级 | 职责与标准 | 权威落点 |
|---|---|---|
| **L1 静态与契约门禁（秒级）** | 目录/断链、三端能力/作用域/错误码/限值/DTO 字段/SQLite 表与列、19 条 `hygieneGate`(H1–H19)、行数硬门、Android `dimensGate`、桌面 **23 项**架构门禁 | [tools/check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) · [tools/hygiene_gate.py](../../tools/hygiene_gate.py) · [desktop/scripts/check-gates.mjs](../../desktop/scripts/check-gates.mjs) |
| **L2 单元测试 + 属性模糊测试（PBT）** | 常规行为 + 对高危底座（路径越界、配置 `null` 归一化、Spill/压缩/旧图逐出）用固定种子随机轰炸 500+ 组脏输入 | `core-rs/crates/*` 单测 · `core/*/src/test/` |
| **L3 黄金快照测试（Golden）** | 对真实运行期 `PRAGMA table_info` 锁死 19 张 `mio.db` 表的列名、类型、`notnull` 与主键 | [docs/specs/sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) · `core-rs/crates/mio-db/src/schema.rs` |
| **L4 零 Mock 真实边界互测** | 拉起本机**最新编译**的真实 `mio-server-rs`，测 Kotlin 严格解码、桌面端 Sidecar CRUD、父子代理 `FULL` 权限真实写文件、真实 Chrome CDP | [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) · [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts) · [real_chrome_cdp_e2e.rs](../../core-rs/crates/mio-server/tests/real_chrome_cdp_e2e.rs) |

> **禁止用 Mock 替代真边界**：跨语言序列化、数据库迁移、浏览器拉起、权限继承、打包产物，必须至少有一条零 Mock 真进程测试覆盖。

---

## 4. Bug 闭环飞轮（Definition of Done，默认自动执行、禁止反问）

修复任何一个细节 Bug，**同时满足以下 5 条才算修完（全部默认自动落盘，绝不再请示用户“要不要登记”）**：
1. **先写必红复现测试**：复现用例在修复前必红、修复后必绿（优先补进真实边界测试而非只改 Mock）；
2. **修根因不打补丁**：若属公共底座缺陷，直接修底座而非在单个调用点特判；
3. **扫全仓同类一次清零**：用正则/AST 全仓搜索同类写法，绝不“只修报错的那一处”；
4. **沉淀为永久门禁并配反例自测**：若该错属于容易再犯的编码坏模式（如吞错、漂移常量、假参数），同提交把规则加进 `hygieneGate` / `contractGate` / `check-gates.mjs`，并在 [tools/test_gates.py](../../tools/test_gates.py) 补正反例自测；
5. **自动归档进防坑手册**：默认同提交合并登记进 [docs/guides/pitfalls.md](pitfalls.md) 对应错因家族（附同类变体与机械锁点，不写流水账）。

---

## 5. 本地物理卡口（Git `pre-commit`）与防旧包纪律

- **托管路径**：[tools/git-hooks/pre-commit](../../tools/git-hooks/pre-commit)，通过 `python tools/install_git_hooks.py`（即 `git config core.hooksPath tools/git-hooks`）启用。
- **每次提交自动秒级拦截**：
  1. 强制运行 `python tools/check_docs_and_contracts.py`（`docGate` + `contractGate` + `hygieneGate`）；
  2. 对本次暂存的 `.kt` / `.rs` / `.ts` / `.tsx` / `.css` 秒级校验硬行数红线（600 / 800）、超 85% 阈值（510 / 680）提前黄灯提醒，并拦截敏感/缓存路径（`keystore/`、`__pycache__/`、`*.pyc`、`*.tsbuildinfo`）；
  3. 凡改动 `tools/` 自动运行 [tools/test_gates.py](../../tools/test_gates.py) 门禁正反例自测；凡改动 `desktop/src/` 自动运行 `node desktop/scripts/check-gates.mjs`（**23 项**架构门禁）。
- **发包防旧包红线**：构建 Windows 便携包（[build-portable.ps1](../../desktop/scripts/build-portable.ps1)）与 Android 16KB `.so`（[build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1)）时自动校验并写入 Git Commit 戳，拒绝静默打包过期旧二进制。
