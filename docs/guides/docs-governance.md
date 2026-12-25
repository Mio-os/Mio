# 文档结构与写作规范

> **状态**：CANONICAL · **最后核对**：2026-12-24 · **覆盖范围**：全仓文档分层、去 AI 口号写作标准与自动化门禁

本规范约定 Mio 仓库内文档、工作区技能（`.agents/skills/`）与目录级 `AGENTS.md` 的分工和写法，目标是**让人和 AI 都能在 30 秒内找到重点，同时靠脚本杜绝断链与契约失真**。

---

## 1. 四层信息分工（渐进加载）

不要把所有说明都塞进根 `AGENTS.md` 或单篇长文，按使用时机分四层存放：

| 层级 | 位置 | 作用与篇幅要求 |
|---|---|---|
| **L1 全局路由** | 根 [AGENTS.md](../../AGENTS.md)（软链 [CLAUDE.md](../../CLAUDE.md)）及子目录 `AGENTS.md` | 常驻上下文。只放开发四步流程、**任务触发路由表**、4 条顶层架构边界与常用验证命令（根文件控制在 100 行以内）。 |
| **L2 任务技能** | `.agents/skills/<name>/SKILL.md` | 按需触发的标准化工程清单（`mio-feature`、`mio-contract`、`mio-tool`、`mio-bugfix`、`mio-release`）。YAML `description` 声明触发条件，正文聚焦具体执行步骤与契约边界。 |
| **L3 现态模块文档** | `docs/{tools,api,plugins,core,clients,specs,guides}/` | 记录系统当前的真实设计、跨模块调用链与数据契约；改动对应域代码时同提交同步更新。 |
| **L4 历史决策与临时草稿** | `docs/adr/`（不可变历史决策）<br>`docs/plans/`（临时施工草稿） | 已生效 ADR 不回改，推翻时新建下一编号 ADR；`docs/plans/` 仅放进行中的草稿，**绝不作为现态依据**，落地后及时清理。 |

---

## 2. 写作风格要求（权威工程规范文风）

编写或更新任何仓库文档与技能文件时，统一采用严谨、客观的现代工程文档文风（对标 OpenAI / Google 工程规范）：

1. **准确客观的专业术语，禁止照搬口语类比或堆砌口号**：使用标准软件工程术语（如“接口契约”、“平台适配层”、“设计系统原语”、“收敛审查”）陈述设计事实与约束。**严禁将讨论时使用的日常口语或硬件比喻（如“主板/内存条/插头”、“手搓”、“瞎操心”、“找茬”）直接写进正式文档**，同时杜绝 `（改完必跑）`、`永久死线`、`第一性铁律`、`物理退役`、`活体防呆账本` 等夸张修辞与满篇粗体。
2. **目录写清“解决什么问题”，不堆易过期的数字**：总览表和索引不要塞满诸如 `26 表 239 列`、`12×7×34`、`295 路径 / 344 端点` 这类每次小改就会失真的统计数字（精确定义以源码和 `contracts.json` 为准）。
3. **短句分行，严禁千字单行泥石流**：每条列表项只讲一件事（2～4 行内讲清即可），禁止用分号和括号把十几个不相关的改动拼成几百上千字的单行长难句。
4. **已被门禁自动拦截的规则不在文档里反复念经**：如果某条编码禁忌已经写进 `hygieneGate` / `dimensGate` / `check-gates.mjs` 并带自解释报错，文档里最多一笔带过或直接省略，把篇幅留给代码看不出来的设计逻辑。

---

## 3. 现态文档格式要求

1. **元数据头**：`docs/{tools,api,plugins,core,clients,specs,guides}/` 下的每篇 `.md` 前 6 行内包含一行标准状态头：
   ```markdown
   > **状态**：CANONICAL · **最后核对**：YYYY-MM-DD · **覆盖范围**：...
   ```
2. **双向索引无孤儿**：
   - 五个业务模块目录（`tools`、`api`、`plugins`、`core`、`clients`）下均包含 `README.md` 索引该目录内全部子文档，且模块 `README.md` 在 [docs/README.md](../README.md) 中登记；
   - `specs/` 与 `guides/` 下的文档直接在 `docs/README.md` 登记；
   - 所有现态文档同步登记在 [docs/INDEX.json](../INDEX.json) 中，其 `codePrefixes` 指向真实存在的源码路径。

---

## 4. 自动化校验清单

每次修改文档、技能或契约后运行：

```powershell
python tools/check_docs_and_contracts.py
python tools/test_gates.py
```

1. **`docGate`（[check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py)）**：
   - 校验根 `CLAUDE.md`（≤ 150 行）、`docs/` 目录白名单、模块索引覆盖率、`docs/INDEX.json` 代码路径锚点；
   - 校验 `.agents/skills/*/SKILL.md` 的 YAML Frontmatter（必填 `name` 与 `description`）；
   - 全量检查根文档、所有子目录 `AGENTS.md`、`.agents/skills/**/*.md` 与 `docs/**/*.md` 中的相对链接 **0 断链**。
2. **`contractGate`（[check_docs_and_contracts.py](../../tools/check_docs_and_contracts.py) + [schema_contract_gate.py](../../tools/schema_contract_gate.py)）**：
   - 以 `contracts.json` 与 `sqlite_columns_golden.json` 为基准，跨 Rust、Kotlin 与 Desktop TypeScript 校验能力枚举、失效域、错误码、工具状态、运行限值、核心 DTO 字段与 SQLite 表列结构一致。
3. **`hygieneGate`（[hygiene_gate.py](../../tools/hygiene_gate.py)，H1–H20）**：
   - 静态扫描 Kotlin 吞错（H1/H2）、Android ViewModel 未兜底 `combine`（H4）、弹窗 `surfaceContainerLowest`（H7）、WebView 主线程 DNS（H16）、符号链接删除（H17）、Harmony XML `XInclude` 崩溃（H19）、主聊天正向列表 `reverseLayout = true` 禁令（H20），以及 Rust 丢弃子进程 `stderr`（H3）、裸 `temp_dir()` / 零值 `.clamp(1, ..)`（H5/H6）、裸 `reqwest::Client::new()`（H8）、无界通道（H12）、大小写敏感协议/路径比对（H18）等常见问题。
4. **客户端专属门禁**：Desktop [check-gates.mjs](../../desktop/scripts/check-gates.mjs)（23 项分层、原语、颜色与尺寸检查）及 Android `./gradlew lineGate architectureBoundaryGate popoverGate dimensGate`。
