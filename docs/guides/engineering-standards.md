# 研发流程与质量工程标准

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：全仓模块化设计准则、六阶段功能研发与零缺陷收敛流程、测试金字塔及本地 Git 门禁

本手册定义 Mio 全仓的核心工程准则、标准研发工作流与多层自动化验证体系。具体领域的操作清单封装在 `.agents/skills/`（`mio-feature`、`mio-contract`、`mio-tool`、`mio-bugfix`、`mio-release`）中，由根 [AGENTS.md](../../AGENTS.md) 统一路由。

---

## 1. 核心工程准则

1. **显式契约解耦与私有实现封闭**：跨层边界（运行时 ↔ 客户端、核心 ↔ 操作系统适配层、业务页面 ↔ 设计系统与主题令牌）通过最小化接口契约通信，禁止在调用侧硬编码具体实现或主题条件分支；单一模块或组件独有的内部状态、辅助逻辑与局部几何保持局部私有，不向全局契约泄漏，也不做缺乏多方消费场景的过度抽象。
2. **能力暴露与访问授权分离**：功能实现与平台适配层对齐宿主设备的真实可操作能力，不在功能层预设人为限制；执行许可统一由权限策略（`PLAN` / `GUARDED` / `FULL`）、工作区信任校验与节点鉴权独立管控。
3. **跨端契约单源维护（SSOT）**：节点能力、SSE 失效域、错误码、线协议枚举、运行限值、核心 DTO 字段与 SQLite 表/列定义，统一以 [contracts.json](../specs/contracts.json) 和 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 为唯一真值源，变更流程遵循 [mio-contract](../../.agents/skills/mio-contract/SKILL.md)。
4. **边界强类型解析（Parse, Don't Validate）**：外部 JSON、数据库记录、工具参数与 HTTP 响应在系统入口一次性反序列化为强类型并完成归一化（如剥离历史 `null`、校验 URL 与路径范围），核心业务逻辑不传递无约束的裸动态字典。
5. **显式错误传播与三补丁止损**：禁止使用空 `catch {}`、缺少 `.onFailure` 的 `runCatching.onSuccess` 或 `.stderr(Stdio::null())` 吞没异常（非关键清理需显式标注 `// best-effort: <原因>`）。同一缺陷连续 3 次局部修补仍未解决时，停止调用点特判，回到基础抽象层重新设计并清查全仓同类实现。

---

## 2. 标准功能研发与零缺陷收敛流程

新功能开发、平台能力扩展与跨模块重构严格执行 [mio-feature](../../.agents/skills/mio-feature/SKILL.md) 的六阶段闭环：

1. **外部技术调研**：编码前先联网检索官方文档、协议标准与成熟行业实现，不单凭模型记忆推断 API 细节。
2. **源码契合度评估**：核查仓库现有模块边界、Trait 接口与设计系统组件，确定复用路径与私有封装范围。
3. **设计简报与前置评审**：在 `docs/plans/` 编写简明实现方案（接口契约、分阶段计划、验证标准），先行审视耦合度与隔离边界，重大变更与用户确认后再动工。
4. **分阶段实现与增量编译**：按依赖层级逐阶段落地代码，**每完成一个阶段立即执行编译与定向测试**，通过后再进入下一阶段。
5. **全仓全量构建验证**：所有阶段完成后，对全仓所有目标（`core-rs` 全 Workspace、Android、Desktop 及跨端契约/文档门禁）执行完整编译与测试验证。
6. **限定范围的缺陷审查（Diff-Scoped Audit，最多 2 轮）**：**仅针对本次任务目标与本次 `git diff` 变更范围**排查客观硬故障（编译错误、崩溃、并发死锁/泄漏、数据错乱、多节点串台及本次改动引入的回归）。严禁做脱离本次改动的全仓漫游挑刺，严禁在审查轮中擅自改动既有 UI 设计或扩写未要求的功能；审查修复最多 2 轮封顶，确认零客观回归后清理临时方案、同步现态文档并提交。

---

## 3. 四层自动化测试与门禁体系

| 层级 | 覆盖职责 | 校验入口 |
|---|---|---|
| **L1 静态与契约门禁** | 文档索引/断链与技能校验、跨端契约与 SQLite 列比对、19 条 `hygieneGate`、单文件行数上限、Android `popoverGate`/`dimensGate`/`styleSocketGate`、Desktop 架构门禁 | [check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) · [hygiene_gate.py](../../tools/hygiene_gate.py) · [check-gates.mjs](../../desktop/scripts/check-gates.mjs) |
| **L2 单元测试与属性测试** | 模块逻辑单测，以及针对路径边界、配置 `null` 归一化、上下文压缩/外置等核心原语的随机边界输入测试 | `core-rs/crates/*` · `core/*/src/test/` · `desktop/tests/` |
| **L3 数据库黄金快照** | 基于运行期真实 `PRAGMA table_info` 校验 SQLite 表结构、列类型、非空约束与主键，以及历史版本幂等迁移 | [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) · `core-rs/crates/mio-db/` |
| **L4 零 Mock 真实进程互测** | 拉起最新编译的 `mio-server-rs` 真实进程，验证 Kotlin 严格解码、Desktop Sidecar 通信、子代理权限继承与 Chrome CDP | [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt) · [sidecarWireContract.test.ts](../../desktop/tests/sidecarWireContract.test.ts) · [real_chrome_cdp_e2e.rs](../../core-rs/crates/mio-server/tests/real_chrome_cdp_e2e.rs) |

---

## 4. 缺陷闭环与本地 `pre-commit` 守卫

- **缺陷修复标准**（详见 [mio-bugfix](../../.agents/skills/mio-bugfix/SKILL.md)）：① 先写必红复现测试；② 修复底层根因并排查全仓同类代码；③ 可静态识别的缺陷直接补充门禁与正反例单测（[test_gates.py](../../tools/test_gates.py)），运行期隐性边界精炼记入 [pitfalls.md](pitfalls.md)，流程步骤缺口更新至对应 `SKILL.md`。
- **本地 Git 钩子**（[tools/git-hooks/pre-commit](../../tools/git-hooks/pre-commit)，通过 `python tools/install_git_hooks.py` 安装）：每次提交自动拦截敏感凭证与构建缓存、校验暂存代码文件行数上限（`.kt`/`.ts`/`.tsx`/`.css` ≤ 600，`.rs` ≤ 800）、运行 `check_docs_and_contracts.py`，并在触及 `tools/`、`desktop/src/` 或 Android `.kt` 时联动执行对应门禁与自测。
- **二进制一致性校验**：修改 `core-rs/` 后构建桌面便携包（[build-portable.ps1](../../desktop/scripts/build-portable.ps1)）或 Android `libmio_ffi.so`（[build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1)）时，打包脚本自动核验 Git Commit 标识，防止封入过期二进制。
