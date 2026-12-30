# 文档排版规范、14 词黑名单与三角色全仓审计手册

> 本文整合全量文档结构与排版规范（源自 Next.js `DOC-CONVENTIONS.md`）、Mio 机械可观测文风与 14 词黑名单，以及「Editor / SWE / Writer」三角色全仓文档审计标准作业流程（源自 Gemini CLI `docs-auditing.md`），配套 [SKILL.md](../SKILL.md) 使用。

## 目录

- [第一部分：文档排版、组件与文风规范](#第一部分文档排版组件与文风规范)
  - [一、YAML Frontmatter 结构规范](#一yaml-frontmatter-结构规范)
  - [二、代码块格式与高亮规范](#二代码块格式与高亮规范)
  - [三、富文档与 MDX 组件约定](#三富文档与-mdx-组件约定)
  - [四、属性与参数表格规范](#四属性与参数表格规范)
  - [五、共享内容复用模式](#五共享内容复用模式)
  - [六、写作语态、结构与 14 词黑名单](#六写作语态结构与-14-词黑名单)
  - [七、文件命名与校验命令](#七文件命名与校验命令)
- [第二部分：三角色全仓文档审计规程](#第二部分三角色全仓文档审计规程)
  - [审计目标与角色总览](#审计目标与角色总览)
  - [阶段 1：Editor 审计（文风与代码准确性）](#阶段-1editor-审计文风与代码准确性)
  - [阶段 2：Software Engineer 审计（漏记特性排查）](#阶段-2software-engineer-审计漏记特性排查)
  - [阶段 3：Technical Writer 实施（采纳日志与落地改稿）](#阶段-3technical-writer-实施采纳日志与落地改稿)

---

# 第一部分：文档排版、组件与文风规范

本部分规定文档元数据、代码块、富文本组件、参数表格、共享复用与机械可观测文风。编写官网文档或 MDX/Markdown 手册时逐项对照；在 Mio 仓库中同时须通过 `python tools/check_docs_and_contracts.py --docs` 校验。

## 一、YAML Frontmatter 结构规范

面向文档站点的 MDX/Markdown 页面顶部使用 `---` 包裹 YAML frontmatter。

### 必填字段

| 字段 | 说明 | 示例 |
|---|---|---|
| `title` | 用于 SEO 与页面主标题的简短名称（建议 2–3 词） | `title: Image Component` |
| `description` | 简明摘要（1–2 句话） | `description: Optimize images using next/image.` |

### 可选字段

| 字段 | 说明 | 示例 |
|---|---|---|
| `nav_title` | 左侧导航栏使用的更短标题 | `nav_title: Image` |
| `source` | 从另一篇主文档拉取共享正文，避免内容双写漂移 | `source: app/api-reference/components/image` |
| `related` | 文末「下一步」关联阅读区 | 见下方 YAML 示例 |
| `version` | 开发阶段状态标识 | `version: experimental` |

### `related` 关联链接格式

```yaml
---
title: My Feature
description: Description here.
related:
  title: Next Steps
  description: Learn more about related features.
  links:
    - app/api-reference/components/image
    - app/guides/optimizing/images
---
```

### `version` 字段允许值

- `experimental`：实验性特性，接口或行为可能调整；
- `legacy`：遗留特性，建议评估替代方案；
- `unstable`：不稳定 API，不建议用于生产环境；
- `RC`：发布候选版本（Release Candidate）。

> **Mio 仓库补充**：在 `.agents/rules/*.md` 与 `.agents/skills/*/SKILL.md` 中，YAML frontmatter 必须严格满足 `tools/check_docs_and_contracts.py` 规则（例如技能文件必含与目录名一致的 `name` 及非空 `description`，规则文件必含合法 `trigger`）。

## 二、代码块格式与高亮规范

### 基础语法

````markdown
```language filename="path/to/file.ext"
code here
```
````

### 核心属性表

| 属性 | 使用时机 | 示例 |
|---|---|---|
| `filename` | 所有源码示例均应标注所属路径 | `filename="app/page.tsx"` |
| `switcher` | 同时提供 TypeScript 与 JavaScript 双版本时成对使用 | `switcher` |
| `highlight` | 需要高亮关键代码行时使用 | `highlight={1,3-5}` |

### TypeScript / JavaScript 双语言切换模式

始终把 **TypeScript 放在前，JavaScript 放在后**：

````mdx
```tsx filename="app/page.tsx" switcher
import type { Metadata } from 'next'

export const metadata: Metadata = {
  title: 'My Page',
}
```

```jsx filename="app/page.js" switcher
export const metadata = {
  title: 'My Page',
}
```
````

### 终端命令规范

命令行片段不加 `filename` 属性（跨平台 shell 使用 `bash`；Mio 在 Windows PowerShell 5.1 环境下明确标注 `powershell` 并用 `;` 串联与检查 `$LASTEXITCODE`）：

````mdx
```bash
pnpm install
```
````

### 行高亮语法

```text
highlight={1}        # 单行高亮
highlight={1,3}      # 多行离散高亮
highlight={1-5}      # 连续区间高亮
highlight={1,3-5,8}  # 组合高亮
```

## 三、富文档与 MDX 组件约定

### 条件分端渲染块（`<AppOnly>` / `<PagesOnly>` 模式）

在共享文档中区分不同路由或平台专属内容时使用成对条件组件：

```mdx
<AppOnly>

This content only appears in App Router documentation.

</AppOnly>

<PagesOnly>

This content only appears in Pages Router documentation.

</PagesOnly>
```

**关键规则**：组件开闭标签内部**必须保留前后空行**，否则 Markdown 解析器无法正确解析其中的 Markdown 语法。

### 面向编码代理的专有注记（`<AgentsOnly>`）

用于在打包文档与纯 `.md` 版本中向 AI 编码代理传达一条短注记，而官网页面对其不渲染任何内容：

```mdx
<AgentsOnly>

> **For coding agents**: To check a loading state, use `instant()` from `@next/playwright`. See the [Instant navigation guide](/docs/app/guides/instant-navigation).

</AgentsOnly>
```

使用约束：
- 只陈述明确事实或指向已有可见文档页的链接；
- 每页至多一条短注记，采用块级写法，内部禁止出现标题（heading）；
- 仅在编码代理缺少该提示就会做错任务时才添加，绝不滥用。

### 明暗双主题图片组件（`<Image>`）

所有带明暗双主题配图的文档均显式声明亮暗两套资源及预留尺寸：

```mdx
<Image
  alt="Description of the image"
  srcLight="/docs/light/image-name.png"
  srcDark="/docs/dark/image-name.png"
  width={1600}
  height={800}
/>
```

### 提示与说明框（Notes and Callouts）

**单行提示**：

```mdx
> **Good to know**: Important information here.
```

**多行提示**：

```mdx
> **Good to know**:
>
> - First point
> - Second point
> - Third point
```

## 四、属性与参数表格规范

在响应式站点或 MDX 文档中，用可横向滚动的容器包裹参数表，避免移动端溢出折行：

```mdx
<div style={{ overflowX: 'auto', width: '100%' }}>

| Prop              | Example             | Type    | Status   |
| ----------------- | ------------------- | ------- | -------- |
| [`src`](#src)     | `src="/image.png"`  | String  | Required |
| [`alt`](#alt)     | `alt="Description"` | String  | Required |
| [`width`](#width) | `width={500}`       | Integer | -        |

</div>
```

### Status 字段允许值

- `Required`：必填项，调用方必须提供；
- `-`：可选项；
- `Deprecated`：已弃用，将在后续版本移除，应注明推荐替代方案。

## 五、共享内容复用模式

当两套文档体系（例如源路由文档与消费端路由文档）需要复用同一份主体说明时，采用单源复用而非复制粘贴：

- **源文档（Source）**（例如 `<docs-root>/01-app/03-api-reference/02-components/image.mdx`）：
  - 承载完整正文；
  - 差异部分用 `<AppOnly>` 与 `<PagesOnly>` 等条件块精准隔离。
- **消费端文档（Consumer）**（例如 `<docs-root>/02-pages/03-api-reference/01-components/image.mdx`）：

```yaml
---
title: Image Component
description: Optimize images using next/image.
source: app/api-reference/components/image
---
```

通过 `source` 字段直接拉取源文档正文，从根源消除文档漂移。

## 六、写作语态、结构与 14 词黑名单

### 语态（Voice）

- **使用指南（Guides）**：教学指导语态，统一使用第二人称“你（you）”面向读者说话；
- **API 与协议参考（API Reference）**：客观技术语态，使用祈使动词直接说明动作（“创建 / create”、“传入 / pass”、“返回 / return”）。

### 清晰度（Clarity）

- 永远用朴素直白的词语替代故作深奥的同义词；
- 指代必须具名明确：写“the `src` prop”或“`src` 属性”，不要笼统地写“this prop / 该属性”；
- 除非随文解释，否则避免堆砌未定义行话。

### 典型页面五段式结构

1. **简短开篇引言**：首句给出定义，讲清它是什么以及为什么存在（what and why）；
2. **最小可运行示例**：紧跟一段开箱即用的最小代码或命令，标明输入、输出、边界与退出码；
3. **详细参考与参数表**：完整枚举选项、默认值、约束与错误码；
4. **多场景实战示例**：按常见用例补充针对性示例；
5. **关联延伸阅读**：通过 frontmatter `related` 或文末「下一步」串联上下游文档。

### 14 词禁用黑名单（零营销废话、禁贬低难度）

严禁在工程文档中使用以下 14 个空洞营销词或居高临下贬低难度的形容词/副词（及其中文对等词“很简单 / 只需 / 轻松 / 显然 / 毋庸置疑 / 无缝 / 强大 / 稳健 / 轻而易举”）：

| 禁用词 | 典型问题 | 机械可观测替代写法 |
|---|---|---|
| `easy` / `easily` | 贬低读者遇到的真实困难，无信息量 | 直接给出精确步骤数、命令或前置条件 |
| `simple` / `simply` | 同上，掩盖隐含前提 | 直接陈述最小配置或单行命令 |
| `just` | 暗示“很简单你早该会”，极易引发挫败 | 直接删去，以祈使动词起句 |
| `leverage` | 空洞商业黑话 | 改用 `use` / “使用” |
| `obviously` / `clearly` | 预设读者已知，读不懂时会反感 | 直接写出推导依据或删去副词 |
| `effortlessly` / `seamlessly` | 无法验证的营销修辞 | 写明具体自动化机制、触发时机或同步延迟 |
| `powerful` / `robust` | 无法量化的空话 | 写明具体吞吐、容错策略、重试次数或门禁覆盖项 |
| `straightforward` / `trivial` | 主观难度评判，非客观事实 | 直接展示具体流程、改动文件数或边界条件 |

### 句法与外链卫生

- **英文与技术散文禁用分号（`;`）拼长句**：拆成独立短句（PowerShell 代码块中的命令串接 `;` 除外）；
- **第一方权威外链**：外部参考链接仅指向官方第一方权威文档域名，禁止链向个人博客或易失效转载页；
- **严格隔离未实装规划**：任何尚未在 `core/` 或客户端落地的演进设计，必须显式隔离至独立章节「规划演进储备（尚未实装）」，严禁混写成现行功能。

## 七、文件命名与校验命令

### 文件命名约定

- 统一使用 `kebab-case`（如 `generate-metadata.mdx`、`ops-and-build.md`）；
- 需要显式顺序的章节目录采用两位数字前缀（如 `01-installation.mdx`）；
- 目录入口页统一命名为 `index.mdx` 或 `README.md`。

### 验证命令对照

原版前端文档站点验证命令：

```bash
pnpm lint              # 全量 lint 校验
pnpm format-fix        # 自动修复格式
pnpm types             # TypeScript 类型检查
```

Mio 仓库对应验证命令（Windows PowerShell 5.1）：

```powershell
# 文档、锚点、断链与仓库路径门禁
python tools/check_docs_and_contracts.py --docs

# 全仓文档 + 机器契约 + 卫生三合一门禁
python tools/check_docs_and_contracts.py

# 官网文档与构建验证
cd website; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build
```

---

# 第二部分：三角色全仓文档审计规程

## 审计目标与角色总览

**核心目标**：确保全部面向用户与开发者的文档准确、时新、严格遵守文档风格指南，并与当前代码库的真实实现 100% 对齐。

整个审计拆分为三个职责清晰、前后串联的角色阶段：
1. **Editor（编辑）**：按风格清单逐篇排查文风、语法、排版、结构违规与代码片段漂移；
2. **Software Engineer（软件工程师）**：主动巡检高信号源码目录与近期变更，揪出漏记特性；
3. **Technical Writer（技术写作）**：综合审定前两阶段报告，逐条记录采纳/驳回依据，安全落地改稿、重跑自动生成脚本并完成格式化与门禁验收。

---

## 阶段 1：Editor 审计（文风与代码准确性）

**角色职责**：系统识别所有违反文风指南的条目以及文档中的技术失实之处，不直接改稿，专注产出高质量审计清单。

### 步骤 1：确定文档审计范围

- 若项目存在导航清单（如 `<docs-root>/sidebar.json`），读取全部可见文档条目，将每个带 `slug` 的项映射为实际文件路径（例如 `<docs-root>` → `<docs-root>/index.md`，`<docs-root>/get-started` → `<docs-root>/get-started.md`），跳过纯外部 `link` 条目；
- 在 Mio 仓库中，全仓审计范围覆盖：根 `README.md`、`AGENTS.md`、`REVIEW.md`、`ARCHITECTURE.md`、四端模块地图（`core/README.md`、`android/README.md`、`desktop/README.md`、`website/README.md`）、`docs/guides/*.md`、`docs/adr/README.md` 以及 `.agents/` 规则与技能。

### 步骤 2：建立审计结果文件

创建一份按日期命名的 Markdown 审计记录：`audit-results-[YYYY-MM-DD].md`（例如 `audit-results-2026-03-13.md`）。

> **Mio 落盘位置**：本审计记录属于过程报告，必须写入当前会话 Artifact 目录（`<appDataDir>\brain\<conversation-id>\`），严禁写入仓库 `docs/` 下。

### 步骤 3：重温风格指南

通读本手册第一部分与当前项目的文档风格准则，统一审稿标尺。

### 步骤 4：逐篇深度审阅

逐一读取步骤 1 列出的每份文档，按以下 **4 大类 25 项细则** 全面排查：

#### A. 语态与语气违规（Voice and Tone Violations）

1. **不专业语气（Unprofessional Tone）**：排查过于随意、带辩护情绪或欠缺专业友好态度的措辞；
2. **迂回或含糊（Indirectness or Vagueness）**：排查冗长绕弯、不够简洁直白的句子；
3. **人称错误（Incorrect Pronoun）**：排查指向读者时使用第三人称或第一人称复数（如“我们 / we”、“他们 / they”、“用户 / the user”），应统一改用第二人称 **“你 / you”**；
4. **被动语态（Passive Voice）**：排查可改写为主动语态的被动句；
5. **时态错误（Incorrect Tense）**：排查不必要的过去时或将来时，统一使用**现在时（present tense）**描述系统行为；
6. **低质词汇（Poor Vocabulary）**：排查未解释行话、俚语、过分口语化用语及上文 14 词黑名单。

#### B. 语言与语法违规（Language and Grammar Violations）

7. **不够简洁（Lack of Conciseness）**：排查可用更短表达替代的臃肿短语或长句；
8. **标点错误（Punctuation Errors）**：排查错用、漏用标点（含英文散文误用分号）；
9. **含糊日期（Ambiguous Dates）**：排查相对时间表述（例如“下周一 / next Monday”），须改写为绝对明确日期（如 `2026-04-15` / `April 15, 2026`）；
10. **不当缩写（Abbreviation Usage）**：排查应当拼全的拉丁缩写（例如用“例如 / for example”替代 `e.g.`，用“即 / that is”替代 `i.e.`）；
11. **产品术语不一致（Terminology）**：核查核心产品术语是否全仓统一（例如 `quota` 与 `limit` 混用、Mio 能力名或错误码大小写漂移）。

#### C. 格式与语法违规（Formatting and Syntax Violations）

12. **缺少开篇概述（Missing Overview）**：检查文档开头是否缺少简短的概述段落；
13. **行宽超限（Line Length）**：检查纯英文折行规范文档中是否存在超过 **80 字符** 的长行（注：Markdown 表格、URL、代码块与无需硬折行的中文段落按项目约定处理）；
14. **大小写错误（Casing）**：排查标题、小节名或专有产品名大小写不一致（如 `Mio`、`StylePack`、`SQLite`）；
15. **列表格式混乱（List Formatting）**：排查列表缩进不一致、编号错乱或标点不统一；
16. **强调格式误用（Incorrect Emphasis）**：粗体（`**bold**`）应仅用于界面 UI 元素或关键结论点；等宽代码字体（`` `code` ``）应严格用于代码标识符、文件名、配置键或命令行输入；
17. **链接质量差（Link Quality）**：排查无信息量锚文本（如“点击这里 / click here”、“查看此处”），须改用描述目标页面的锚文本；
18. **图片替代文本缺陷（Image Alt Text）**：排查缺失 `alt` 或描述空洞无意义的图片。

#### D. 结构违规（Structure Violations）

19. **缺少结论前置（Missing BLUF）**：复杂章节或文档开头缺少“Bottom Line Up Front”核心结论摘要；
20. **实验特性缺少标注（Experimental Feature Notes）**：实验性或未实装特性未加标准提示框明确标注；
21. **标题层级跳跃（Heading Hierarchy）**：存在跳级标题（如 `##` 直接跳到 `####`）；
22. **操作步骤不清晰（Procedure Clarity）**：操作步骤未以祈使动词开头，或把**前提条件放在了动作指令之后**（正确顺序：“若需 X，请执行 Y”，而非“执行 Y，如果你需要 X”）；
23. **特殊提示框误用（Element Misuse）**：Note、Tip、Warning、Caution 语义混用或过度堆砌；
24. **冗余目录检查（Table of Contents）**：按站点规范排查不该手动堆砌的冗余目录（注意区分：站点自带侧边 TOC 的页面不手写目录，而无侧边导航的 `references/*.md` 超过 100 行时按 `docGate` 约定附顶部 GFM TOC）；
25. **缺少下一步引导（Missing Next Steps）**：操作指南类文档末尾缺少“下一步 / Next steps”或关联阅读指引。

#### E. 代码准确性实证核验（Verify Code Accuracy）

只要文档包含任何代码片段、Shell 命令、API 调用、文件路径、版本号或配置示例，**必须**深入源码目录检索并读取真实代码确认其现行有效：
- 通用项目：在 `<packages-dir>/` 或对应源码树检索核对；
- Mio 仓库：对照 `core/`、`android/`、`desktop/`、`website/`、`tools/` 与 `docs/specs/contracts.json` 核对版本、Crate/模块名、CLI 参数、环境变量与默认常量。

#### F. 审计发现记录格式

每一条违规或失实发现均按统一格式追加写入 `audit-results-[YYYY-MM-DD].md`：
- **文件路径**：精确到相对路径（必要时附行号）；
- **违规类别与描述**：例如 `Violation (Language and Grammar): Uses 'e.g.'` 或 `违规（代码失实）：文档引用了已改名的旧参数`；
- **清晰可执行建议**：例如 `Recommendation: Replace 'e.g.' with 'for example'.` 或 `建议：改为主动语态并替换为现行源码参数 --port`。

---

## 阶段 2：Software Engineer 审计（漏记特性排查）

**角色职责**：从源码与近期迭代出发，主动挖掘“代码已经上线但文档遗漏或滞后”的特性，并将清单移交技术写作阶段。

### 步骤 1：主动巡检高信号源码区域

必须重点审查以下高信号区域，逐一核对是否已在文档中覆盖：

- **CLI 命令与入口**：原版关注 `<packages>/cli/src/commands/`；Mio 对应审查 `core/crates/mio-server/` 与启动 CLI 参数、`MIO_*` 环境变量；
- **内置 Agent 工具集**：原版关注 `<packages>/core/src/tools/`；Mio 对应审查 `core/crates/mio-tools/`、`descriptors.rs` 与工具权限矩阵；
- **配置与契约 Schema**：原版关注 `<packages>/cli/src/config/settings.ts`；Mio 对应审查 `core/crates/mio-model/`、`core/crates/mio-kernel/`、`docs/specs/contracts.json`、`docs/specs/provider_catalog.json` 与 `docs/specs/sqlite_columns_golden.json`。

### 步骤 2：审查近期变更与发布记录

检查近期的稳定版 Changelog、Release Notes、git 提交历史与公告，确认所有新引入的重要功能、开关或破坏性变更均已同步进入对应文档。

### 步骤 3：评估取舍与登记发现

判断每项特性是否已获得充分文档覆盖：
- 不必把每处内部实现细节逐字搬上文档；
- 但凡面向用户或开发者的重要特性、配置项、安全边界或工作流变更，都应有清晰归属的文档段落或独立指南；
- 将漏记条目追加至 `audit-results-[YYYY-MM-DD].md`，写明**特性简述、源码证据路径以及建议写入的目标文档位置**。

---

## 阶段 3：Technical Writer 实施（采纳日志与落地改稿）

**角色职责**：统筹消化 Editor 与 Software Engineer 两份输入，理性裁决每条建议的去留，安全实施改稿并留下完整可审计决策记录。

### 步骤 1：通读全量审计报告

完整阅读 `audit-results-[YYYY-MM-DD].md`，梳理所有文风违规、代码失实与漏记特性条目。

### 步骤 2：逐条决策并维护采纳日志

创建或更新实施日志 `audit-implementation-log-[YYYY-MM-DD].md`（Mio 中同样落盘至会话 Artifact 目录）。

- **全量留痕要求**：针对审计报告中的**每一条建议**，必须明确登记最终裁决——**采纳（Accepted）/ 修改后采纳（Modified）/ 驳回（Rejected）**——并写清具体理由或源码依据；
- 这份日志是后续 PR 人工评审与独立复检的关键审计凭证，不可省略。

### 步骤 3：安全实施改稿与三大替换护栏

针对每一条获批建议，读取目标文档并使用精确局部替换工具（`edit_file` / `replace`）落地修改（注意精确匹配空白与换行；多处相同简单词条可批量替换，新建缺失文档使用 `write_file`；修复断链时核对真实目标路径并同步润色锚文本）。

**三大字符串替换安全护栏（String Replacement Safeguards，每改必核）**：

1. **保护代码块与标识符（Preserve Code Blocks）**
   - 显式复核确认：没有任何围栏代码块、行内代码片段、终端命令或文件路径被误改大小写或错替文本。
2. **保护字面字符串（Preserve Literal Strings）**
   - 绝不篡改原文引用的报错信息、界面文案原句或系统日志。
   - **经典反例警示**：即便文风规则要求删掉填充词 `please`，也**绝对不可**删掉报错原文 `Error: Please contact your administrator` 中的 `Please`。
3. **校验句首大小写（Verify Sentence Casing）**
   - 当你从句首或列表项开头删去填充词（如 `Please`、`Just`、`Simply`）后，务必检查接替成为句首的下一个单词是否已正确改为首字母大写。

### 步骤 4：执行自动生成与契约同步脚本

部分文档页或派生配置表由代码自动生成，严禁手工魔改覆盖，必须在手工改稿后（尤其是按 SWE 建议调整配置/契约说明后）运行对应生成与同步脚本：
- 通用项目示例：`npm run docs:settings`（配置参考）、`npm run docs:keybindings`（快捷键参考）；
- Mio 仓库：按触及契约运行 `docs/specs/` 对应生成或校验脚本，并执行 `python tools/check_docs_and_contracts.py`。

### 步骤 5：格式化与交付验收

- **依赖就绪**：若项目格式化命令因依赖缺失失败，先执行包管理器安装命令补齐依赖，再运行格式化脚本（如 `pnpm format` / `npm run format`）；
- **门禁与复检闭环**：在 Mio 中，全仓审计或改动超过 3 份文档后，运行 `python tools/check_docs_and_contracts.py --docs` 确认零断链、零失效锚点、零幽灵路径，随后交棒 `check-review-ask` 完成独立只读复检再进入 `check-verify`。
