# 文档治理与防漂移规约

> **状态**：CANONICAL · **最后核对**：2026-12-23 · **覆盖范围**：全仓（Rust / Android / Desktop / Web / Website）

本规约采用 **模块化 Diátaxis + Docs-as-Code 机械门禁**，把权威文档按清晰业务模块建文件夹管理，并以确定性门禁杜绝断链与漂移。

---

## 1. 两类文档边界（绝对不可混用）

| 类别 | 目录 | 定位 | 纪律 |
|---|---|---|---|
| **权威模块区（Canonical）** | `docs/tools/`（工具）<br>`docs/api/`（HTTP/SSE 接口）<br>`docs/plugins/`（插件/钩子/技能/MCP）<br>`docs/core/`（Rust 真核子系统）<br>`docs/clients/`（Android/Desktop/Web）<br>`docs/specs/`（机器契约/上限/词典）<br>`docs/guides/`（规范/门禁/运维/踩坑）<br>`docs/adr/`（不可变架构决策录） | **唯一现态真相源**。每个业务模块独立成文件夹，文件夹内必有 `README.md` 说明模块总览格式与完整目录，下挂各子域逻辑详解。 | 一律写**现在时真实代码逻辑**（含单接口跨多逻辑的完整链路与已核实缺口）；改代码涉及对应域必须**同提交同步更新**；受 `docGate` + `contractGate` 强制保护。 |
| **临时草案区（Ephemeral）** | `docs/plans/` | 仅放进行中的临时草案。 | **严禁当作现态真相源或长期参考**；落地同步权威区后直接删除。 |

---

## 2. 权威文档写法硬标准

1. **统一标准头**：所有权威 `.md` 文件前 6 行内必须包含：
   ```markdown
   > **状态**：CANONICAL · **最后核对**：YYYY-MM-DD · **覆盖范围**：...
   ```
2. **模块总览 + 目录双层防孤儿**：
   - 每个模块目录（`tools`、`api`、`plugins`、`core`、`clients`）必须包含 `README.md`，在 `docs/README.md` 登记；
   - 模块内每一篇子文档必须同时登记在该模块的 `README.md` 与全局 [docs/INDEX.json](../INDEX.json) 中，确保 0 孤儿、0 幽灵条目；
   - `specs/` 与 `guides/` 扁平权威文档直接登记在 `docs/README.md` 与 `docs/INDEX.json`。
3. **只写当下真实逻辑，ADR 严格不可变**：已废弃模块不留假现役说明；重大架构转向通过新增 `docs/adr/NNNN-*.md` 并标注 `Supersedes` 记录，绝不原地篡改旧 ADR 历史结论。
4. **源码锚点可机器校验**：所有相对路径文件链接均由 `docGate` 逐条校验真实存在。

---

## 3. 全套机器门禁清单（不靠口头自觉）

每次改动核心代码或文档后，必须通过：

```powershell
python tools/check_docs_and_contracts.py
python tools/test_gates.py
# 或 Gradle 入口
./gradlew docGate contractGate hygieneGate
```

1. **`docGate`（[check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py)）**：
   - 禁复辟旧 `design/`；校验 `CLAUDE.md <= 150` 行；锁定 `docs/` 顶层白名单目录；
   - 校验所有模块目录均含 `README.md` 且索引全部子文档、所有权威文档均具标准头并在 `docs/INDEX.json` 登记且代码锚点真实存在；
   - 全量扫描 `README.md`、`AGENTS.md`、`CLAUDE.md`、`ARCHITECTURE.md`、`CHANGELOG.md`、`core-rs/AGENTS.md`、`desktop/AGENTS.md`、`website/README.md` 与 `docs/**/*.md`，**0 断链**。
2. **`contractGate`（[check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) + [schema_contract_gate.py](../../tools/schema_contract_gate.py)）**：
   - 以 [contracts.json](../specs/contracts.json) 与 [sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) 为真相源；
   - 机械比对 **19** `nodeCapabilities`、**32** `invalidateScopes`、**6** `errorCodes`、**10** 态 `ToolCallStatus`、**14** 项 `agentLimits`、**7 大核心 DTO（99 字段）**与 **3 库 26 表 239 列**。
3. **`hygieneGate`（[hygiene_gate.py](../../tools/hygiene_gate.py)，共 19 条规则 H1–H19）**：
   - **H1–H2**：禁 Kotlin 静默吞错（缺 `.onFailure` 的 `runCatching.onSuccess` 与空 `catch`）；
   - **H3**：禁 Rust `crates/` 与 `platforms/` 丢弃子进程 `.stderr(Stdio::null())`；
   - **H4**：禁 Android `ViewModel` 无兜底辅助流接入骨架屏 `combine(...)`；
   - **H5–H6**：禁 Rust 生产代码裸 `std::env::temp_dir()` 与零值静默 `.clamp(1, ..)`；
   - **H7**：禁 `feature/*` 弹窗裸用 `surfaceContainerLowest`；
   - **H8–H11**：禁裸 `reqwest::Client::new()`、远程层 `runCatching`、`mapLatest` 裸 `runCatching` 与线程双启动；
   - **H12–H15**：禁 Rust 无界通道 `unbounded_channel`、Windows 裸 Shell 调用等；
   - **H16**：禁 Android WebView `shouldOverrideUrlLoading` 主线程阻塞 DNS；
   - **H17**：禁 Kotlin 生产代码裸用 `deleteRecursively()`（须用不跟随符号链接的 `deleteTreeNoFollow`）；
   - **H18**：禁 Rust 生产代码对环境变量开关、RFC 协议前缀（`http(s)://`/`ws(s)://`/`file://`/`bytes=`/`Bearer `）、`.git` 目录名与 `path.extension()` 做大小写敏感比对（须统一走 `mio_model::text_case` 原语）；
   - **H19**：禁 Kotlin 生产代码在 Android XML 解析器上调用 `isXIncludeAware` / `setXIncludeAware(...)`（Android Harmony `DocumentBuilderFactoryImpl` / `SAXParserFactoryImpl` 运行期抛 `UnsupportedOperationException`）。
4. **Desktop 23 项门禁（[check-gates.mjs](../../desktop/scripts/check-gates.mjs)）**与 **Android Gradle 门禁（`lineGate` / `architectureBoundaryGate` / `popoverGate` / `dimensGate`）**：连同本地 `pre-commit`（禁暂存 `keystore/`/`.env*`/`local.properties`/`__pycache__`/`*.pyc`/`*.tsbuildinfo`，超 85% 行数预警，改 `tools/` 自动跑 `test_gates.py`）及云端 `.github/workflows/gates.yml` 构成全栈防线。
