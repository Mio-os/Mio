# 文档治理与防漂移规约

> **状态**：CANONICAL · **最后核对**：2026-12-15 · **覆盖范围**：全仓

本规约参考行业通用 Monorepo（Docs-as-Code + ADR + Contract-First Gate）标准，将仓库文档严格划分为**两大物理隔离区**，并以确定性机器门禁杜绝漂移。

---

## 1. 两类文档边界（绝对不可混用）

| 类别 | 目录 | 定位 | 纪律 |
|---|---|---|---|
| **第一类：权威区（Canonical）** | `ARCHITECTURE.md`<br>`docs/README.md`<br>`docs/architecture/`<br>`docs/specs/`<br>`docs/adr/`<br>`docs/guides/`<br>`CHANGELOG.md` | **唯一现态真相源**——用于快速核验项目当前真实达成状态、协议契约与硬约束。 | 一律写**现在时真实已落地状态**；改代码涉及对应域必须**同提交同步更新**；受 `docGate` + `contractGate` 强制保护。 |
| **第二类：临时区（Ephemeral）** | `docs/plans/` | 仅放进行中的临时设计草稿或大任务执行清单。 | **严禁当作现态真相源、严禁长期堆积或大量参考**；任务落地并同步进权威区后，直接删除临时计划文件（历史留 Git）。 |

---

## 2. 权威文档写法硬标准

1. **统一标准头**：`docs/{architecture,specs,guides}/*.md` 顶部 5 行内必须包含：
   ```markdown
   > **状态**：CANONICAL · **最后核对**：YYYY-MM-DD · **覆盖范围**：Rust / JVM / Android / Desktop
   ```
2. **只写当下真实状态，不写历史考古**：已废弃方案、旧字段名、一次性排查过程一律不写入权威文档；重大决策原因只记在不可变的 `docs/adr/NNNN-*.md` 中（变更则新写 ADR 标注 `Supersedes`）。
3. **源码锚点必须可校验**：所有相对路径代码链接必须指向真实存在的文件，由 `docGate` 自动验链，源码删改名后文档未更新直接红灯阻断。
4. **总索引零孤儿**：`docs/{architecture,specs,guides}/` 下每篇权威文档必须登记在 [docs/README.md](../README.md) 与 [docs/INDEX.json](../INDEX.json) 中。

---

## 3. 机器门禁（不靠口头自觉）

每次改动核心代码或文档后，必须通过：

```powershell
python tools/check_docs_and_contracts.py
# 或
./gradlew docGate contractGate hygieneGate
```

- **`docGate` 校验**：
  1. 根目录禁止复辟旧 `design/` 目录；`docs/` 顶层仅允许 `README.md`、`INDEX.json`、`architecture/`、`specs/`、`adr/`、`guides/`、`plans/`；
  2. 每篇权威文档均带标准头部、均在 `docs/README.md` 与 `docs/INDEX.json` 登记（0 孤儿、0 幽灵条目）；
  3. 扫描 `AGENTS.md`/`CLAUDE.md`、`ARCHITECTURE.md` 与 `docs/**/*.md` 全部相对路径文件链接，**0 断链**；
  4. `docs/INDEX.json` 中的全部代码路径前缀均真实存在。
- **`contractGate` 校验**：
  1. 以 [docs/specs/contracts.json](../specs/contracts.json) 为唯一机器契约真相；
  2. 机械提取并三方逐字比对 **Rust `mio-model/src/protocol.rs`**、**Kotlin `core/server-api/.../ServerProtocol.kt` & `ServerEvents.kt`** 与 **Desktop `desktop/src/api/capabilities.ts`** 的全部 `nodeCapabilities`（19 项）、`invalidate_scopes`（32 项）、`error_codes`（6 项）与协议版本；
  3. 机械比对 `agentLimits`（13 项跨端单源限值常量）、`coreDtoFields`（7 大核心 DTO 共 99 项三端字段）以及 `sqliteTables` / [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json)（3 库 26 表 238 列在 Room `1.json` 与 Rust DDL 间的列名/类型/`NOT NULL`/主键逐列一致）；
  4. 任意一端私增/删/拼错一个字面量或改漂移限值/列名，门禁当场报错。
- **`hygieneGate` 校验**（[tools/hygiene_gate.py](../../tools/hygiene_gate.py) + 桌面端第 18 项门禁 `silentCatchLeaks`）：
  1. 禁止 Kotlin 生产代码中出现无 `.onFailure` / 无诊断日志且未声明 `// best-effort:` 的 `runCatching { ... }.onSuccess` 静默吞错；
  2. 禁止 Kotlin 生产代码中出现无日志且无说明注释的空 `catch (e: Type) {}`；
  3. 禁止 Rust 核心与平台插头（`core-rs/crates/`、`core-rs/platforms/`）使用 `.stderr(Stdio::null())` 丢弃外部子进程崩溃诊断（确属尽力而为进程清理需标注 `// best-effort: <原因>`）；
  4. 逐 `combine(...)` 块检查 Android `feature/**/*ViewModel.kt`，禁止未兜底的辅助 Repository 流接入含 `loaded = false` 骨架屏的 `combine(...)`（防止单流异常拖死整页）；
  5. 禁止桌面端 `src/api/` 与 `src/store/` 出现无原因注释的裸空 `catch {}`；`pre-commit` 同步禁止暂存 `keystore/`、`__pycache__/`、`*.pyc` 与 `*.tsbuildinfo`，对超 85% 行数阈值（`.rs > 680` / `.kt,.ts,.tsx,.css > 510`）发出提前黄灯预警，并在改动 `tools/*.py` 时自动执行 [tools/test_gates.py](../../tools/test_gates.py) 正反例自测。
- **真边界跨端契约与双核互认测试**（零 Mock，详见 [engineering-standards.md](engineering-standards.md)）：
  - Android/JVM [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt)、[DualCoreSqlitePingPongTest.kt](../../core/database/src/jvmTest/kotlin/com/mine/mio/core/database/DualCoreSqlitePingPongTest.kt) 与桌面端 [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts) 均自动拉起本机**最新编译**的真实 `mio-server-rs`，全量验真跨语言严格解码、脏数据与双向 SQLite 互通。
