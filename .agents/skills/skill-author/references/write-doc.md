# 工程文档与契约编写指南（L2 模块地图 / L5 `docs/` & 会话 Artifact）

本指南用于编写和维护仓库 `docs/` 下的工程文档、根架构说明与会话 Artifact。若内容是给 Agent 遵守的行为红线或工作流，请分别改读 [write-rule.md](write-rule.md) 或 [write-skill.md](write-skill.md)。

## 一、唯一合法目录归属（受 `docGate` 强校验）

`docs/` 顶层**严格仅允许** `specs/`、`adr/`、`guides/` 三个目录，**严禁**创建 `docs/superpowers/`、复辟 `design/` 或新增其他顶层目录：

| 文档类型 | 唯一合法路径 | 定位与核心要求 | 必跑校验 |
|---|---|---|---|
| **机器强校验契约** | `docs/specs/contracts.json` · `provider_catalog.json` · `sqlite_columns_golden.json` | 跨端 DTO、错误码、SSE 作用域、能力词典、模型目录与 SQLite 表列单一真源；变更必须同步代码生成与三端实现 | `python tools/check_docs_and_contracts.py` |
| **架构决策记录（ADR）** | `docs/adr/<NNNN>-kebab-title.md` + `docs/adr/README.md` | 记录重大、不可逆或跨端架构决策背景、备选权衡、**显式 `Out of Scope` / 阶段性边界**、**被否决方案的适用条件（`REJECTED ≠ PROHIBITED`，注明版本/环境与重评前提）**与**探路实验记录（执行态 `PLANNED/RUNNING/COMPLETED/ABORTED` 与结论 `SUPPORTED/NOT_SUPPORTED/INCONCLUSIVE` 分开）**；已 `Accepted` 的记录**永不回改**，推翻须新建下一编号并写 `Supersedes: ADR-NNNN`；**必须在 `docs/adr/README.md` 索引**（漏索引会被 `docGate` 拦死） | `python tools/check_docs_and_contracts.py --docs` |
| **人类操作/构建指南** | `docs/guides/<topic>.md`（如 `ops-and-build.md`） | 面向开发者/运维的长期手册（构建、签名、发版、`adb`、环境变量）；所有命令使用 Windows PowerShell 5.1 语法（`;` 分隔，无 `&&` / POSIX 工具） | `python tools/check_docs_and_contracts.py --docs` |
| **全仓架构与总览** | `ARCHITECTURE.md` · `README.md` | 顶层模块依赖图、边界与项目入口；只放长期稳定事实，不放短期任务清单 | `python tools/check_docs_and_contracts.py --docs` |
| **一次性过程文档** | 会话 Artifact（`<appDataDir>\brain\<conversation-id>\*.md`） | 设计稿（`*_design.md`）、全仓侦察（`*_recon.md`）、阶段一契约与测试题（`*_spec.md`）、任务计划（`*_plan.md`）、深度审计报告（`*_audit.md`）**一律写此处，严禁入仓库 `docs/`** | — |

## 二、编写质量底线

1. **纯中文、零断链**：所有相对 Markdown 链接须指向真实存在文件（`docGate` 全量校验）；严禁引用已退役路径或不存在的旧目录名。
2. **人机分离**：`docs/guides/` 与 `ARCHITECTURE.md` 给人类和全局认知看，不往里面塞 Agent 流程纪律；Agent 的操作约束一律归口 `.agents/`（L0–L4）。
3. **图表统一 Mermaid**：架构图、时序图、流程图一律用 Mermaid，不放 ASCII 乱图或 Graphviz。
4. **真源同步**：文档中引用的命令、路径、表列、环境变量必须对照当前源码与构建脚本核实，严禁凭记忆写过时路径。
