---
name: docs-sync
description: 在代码功能、模块目录、CLI 参数、MIO_* 环境变量、协议鉴权、沙箱策略、插件/钩子机制或视觉架构发生变更后同步更新工程文档（AGENTS.md、ARCHITECTURE.md、四端 README.md、docs/guides/*.md、docs/adr/），绘制明暗双主题架构 SVG，或对全仓文档开展陈旧失真与漏记特性三角色审计时使用。
---

# Mio 源码→文档同步、机械可观测文风与三角色文档审计

**核心原则：源码是唯一事实源，文档只记录真实已实装行为与明确隔离的规划储备；绝不把未落地蓝图写成现行功能，也绝不遗留陈旧数字与死路径。**

完整排版/文风/三角色审计规程见 [references/doc-conventions-and-auditing.md](references/doc-conventions-and-auditing.md)，明暗双主题架构图绘制与 4px 墨迹审图规范见 [references/docs-diagrams-spec.md](references/docs-diagrams-spec.md)。

## 一、源码变更 → 必同步文档映射表

| 代码变更域 | 必同步文档锚点 |
|---|---|
| 新增/调整目录、crate、Gradle 模块或依赖边界 | `ARCHITECTURE.md` + 对应端 `{core,android,desktop,website}/README.md` |
| CLI 参数、`MIO_*` 变量、打包签名、门禁数量或 CI | `docs/guides/ops-and-build.md` + `README.md` |
| `/api/v1/*` 鉴权、能力表、DTO、8 大 `ApiErrorCodes` | `docs/specs/contracts.json` + `docs/guides/protocol-and-auth.md` |
| 路径网关、沙箱、Hook、插件或技能指纹 | `docs/guides/sandbox-and-security.md` + `docs/guides/plugins-hooks-and-skills.md` |
| 色彩引擎、StylePack、叠层或官网视觉 | `docs/guides/design-system-and-stylepacks.md` + `website/README.md` |
| Agent 循环、压缩、记忆、测试或行为评测 | `docs/guides/agent-harness-and-memory.md` + `docs/guides/testing-benchmarks-and-evals.md` |
| 不可逆架构决策与显式 `Out of Scope` | `docs/adr/NNNN-*.md` + 索引入 `docs/adr/README.md` |

## 二、机械可观测文风与 14 词黑名单（零营销废话）

1. **14 词禁用黑名单**：严禁使用贬低难度或空洞营销词——`easy`、`easily`、`simple`、`simply`、`just`、`leverage`、`obviously`、`clearly`、`effortlessly`、`seamlessly`、`powerful`、`robust`、`straightforward`、`trivial`（及其中文对等词“很简单/只需轻松/显然/无缝强大”）。
2. **结构与链接卫生**：
   - **首句定义 + 紧跟最小可运行代码/命令**，直接写输入、输出、边界与退出码；
   - **英文/技术散文禁用分号（`;`）**拼长句（PowerShell 代码块命令串接除外）；
   - **外部链接仅指向第一方权威官方文档域名**（禁止链向第三方个人博客或易失效转载）；
   - 任何尚未在 `core/` 实装的演进方案必须显式隔离至 `规划演进储备（尚未实装）` 独立章节。
3. **明暗双主题架构 SVG**：绘制矢量图时使用 CSS `prefers-color-scheme` 或双套配色适配明暗双主题，图形外缘统一留白 **`4px`** 边距防裁剪，文字显式指定跨平台字体族与可读对比度。

## 三、三角色全仓文档审计（Editor / SWE / Writer）与复检闭环

对全仓文档做陈旧失真与漏记特性体检时，按三角色分工执行：
1. **Editor（结构与可读性编辑）**：审层级边界、14 词黑名单、去重与导航可达性；
2. **SWE（源码实证工程师）**：逐条核对文档中的路径、数字、默认常量、CLI 选项与源码是否 100% 一致，揪出图文矛盾与漏记特性；
3. **Writer（落地改稿并附采纳日志）**：统一吸收修改并输出结构化 **Writer 采纳日志**（`采纳 / 驳回 + 源码依据`）。
4. **验收与复检**：改动 `<=3` 份轻量字面微调跑 `python tools/check_docs_and_contracts.py --docs`；**改动 `>3` 份文档或涉及 `AGENTS.md`/`REVIEW.md`/`global-redlines.md` 时，必须交棒 `check-review-ask` 完成独立只读复检**再进 `check-verify`。
