# 技能编写解剖、20-Query 触发调优与三角色双盲评测全典

> 来源全量移植：Anthropic `skill-creator/SKILL.md` 及三大评测子代理规范（`agents/grader.md`、`agents/comparator.md`、`agents/analyzer.md`），去除跨文件重复套话，完整保留全部编写解剖、迭代闭环、20-Query 触发优化、Rubric 评分表、JSON 协议与反偏差纪律。

## 目录

- [一、技能编写生命周期与核心解剖](#一技能编写生命周期与核心解剖)
  - [1.1 迭代总流与沟通语境校准](#11-迭代总流与沟通语境校准)
  - [1.2 捕获意图、深度访谈与前置调研](#12-捕获意图深度访谈与前置调研)
  - [1.3 编写 `SKILL.md`：Frontmatter、三层渐进披露与写作风格](#13-编写-skillmdfrontmatter三层渐进披露与写作风格)
  - [1.4 编写首批 2–3 道真实测试考题](#14-编写首批-23-道真实测试考题)
- [二、技能评测运行、人工复核与迭代改进闭环](#二技能评测运行人工复核与迭代改进闭环)
  - [2.1 工作区目录组织与 Step 1–5 连续执行链](#21-工作区目录组织与-step-15-连续执行链)
  - [2.2 改进技能的四大思维原则与停止条件](#22-改进技能的四大思维原则与停止条件)
  - [2.3 不同宿主环境适配与更新既有技能规范](#23-不同宿主环境适配与更新既有技能规范)
- [三、Description 触发精准度优化（20-Query 协议）](#三description-触发精准度优化20-query-协议)
  - [3.1 生成 20 条真实触发评测集（正例 + 棘手近邻负例）](#31-生成-20-条真实触发评测集正例--棘手近邻负例)
  - [3.2 人工签核与自动化 60/40 训练/测试闭环](#32-人工签核与自动化-6040-训练测试闭环)
  - [3.3 理解技能触发机理与结果应用](#33-理解技能触发机理与结果应用)
- [四、Grader 判分官子代理协议（`grader.md` 全量）](#四grader-判分官子代理协议gradermd-全量)
  - [4.1 双重职责、输入与 8 步标准流程](#41-双重职责输入与-8-步标准流程)
  - [4.2 严格判分门槛、完整 `grading.json` Schema 与准则](#42-严格判分门槛完整-gradingjson-schema-与准则)
- [五、Blind Comparator 双盲裁判子代理协议（`comparator.md` 全量）](#五blind-comparator-双盲裁判子代理协议comparatormd-全量)
  - [5.1 角色定位、输入与 7 步双盲评判流程](#51-角色定位输入与-7-步双盲评判流程)
  - [5.2 二维评分 Rubric、完整 `comparison.json` Schema 与反偏见准则](#52-二维评分-rubric完整-comparisonjson-schema-与反偏见准则)
- [六、Post-hoc Analyzer 事后归因官与基准分析师协议（`analyzer.md` 全量）](#六post-hoc-analyzer-事后归因官与基准分析师协议analyzermd-全量)
  - [6.1 模式 A：双盲解封与胜负归因（8 步流程 + JSON 协议）](#61-模式-a双盲解封与胜负归因8-步流程--json-协议)
  - [6.2 模式 B：跨轮次基准结果模式洞察（6 步流程 + DO/DO NOT）](#62-模式-b跨轮次基准结果模式洞察6-步流程--dodo-not)

---

## 一、技能编写生命周期与核心解剖

### 1.1 迭代总流与沟通语境校准

创建与持续优化一个技能的高层闭环如下：
1. 明确技能要做什么以及大致如何执行；
2. 撰写技能初稿；
3. 设计少量真实测试提示词，在挂载该技能的 Agent 上实跑；
4. 协同用户做**定性 + 定量**双重评估（运行期间并行起草定量断言，运行结束后借助 Review Viewer 向用户同时展示产物与定量指标）；
5. 依据用户评审反馈与定量基准暴露的硬伤重写技能；
6. 循环迭代直至满意，再扩大测试集做大规模复验；
7. 技能定型后，运行独立的 Description 触发优化闭环打磨精准触发率。

> 沟通语境校准：面向不同技术背景的用户动态调整术语密度——“evaluation / benchmark”通常可直接使用，而“JSON / assertion”在用户未流露熟悉度之前应顺带给出一句话通俗解释；若用户只要快速打磨初稿不需要完整评测流水线，也应灵活配合。

### 1.2 捕获意图、深度访谈与前置调研

1. **优先从当前会话历史萃取**：若用户刚走完一段工作流并说“把它沉淀成技能”，先从上下文提炼已用工具、步骤顺序、用户纠偏点与观察到的输入输出格式，仅就缺口向用户确认：
   - 这个技能要赋予 Agent 什么能力？
   - 何时应当触发（哪些真实用户表述或语境）？
   - 期望的产出格式是什么？
   - 是否需要配套自动化测试用例？（具备客观可核验产出的技能——文件转换、数据抽取、代码生成、固定工作流——强受益于测试用例；纯主观风格/审美类技能可跳过硬断言，给出默认建议由用户拍板。）
2. **前置访谈与并行调研**：在写测试提示词之前，先主动问清边界条件、输入输出格式、示例文件、成功标准与外部依赖；善用已有文档搜索/MCP 并行调研同类技能与最佳实践，减轻用户重复口述负担。

### 1.3 编写 `SKILL.md`：Frontmatter、三层渐进披露与写作风格

#### A. Frontmatter 关键字段

- **`name`**：技能唯一标识符（与目录名一致）；
- **`description`**：主触发机制，必须同时写清**做什么**与**何时触发的具体语境**（所有触发条件一律放在 `description`，不要埋在正文里）。由于模型普遍存在**触发不足（undertrigger）**倾向，描述需要适度主动、外延清晰：
  - 偏弱反例：`"How to build a simple fast dashboard to display internal data."`
  - 强触发正例：`"How to build a simple fast dashboard to display internal data. Make sure to use this skill whenever the user mentions dashboards, data visualization, internal metrics, or wants to display any kind of company data, even if they don't explicitly ask for a 'dashboard.'"`
- **`compatibility`**：可选，仅在依赖特定外部工具或环境时填写。

#### B. 技能目录解剖与三层渐进披露（Progressive Disclosure）

```text
skill-name/
├── SKILL.md            # 必需：YAML frontmatter (name, description) + 核心指令
└── 随包资源（可选）
    ├── scripts/        # 确定性、重复性任务的可执行脚本（执行时不占用上下文）
    ├── references/     # 按需懒加载的长参考手册与细则
    └── assets/         # 产出引用的静态素材（模板、图标、字体）
```

三层加载梯度：
1. **元数据层（`name` + `description`）**：常驻上下文（约 100 词）；
2. **`SKILL.md` 正文层**：技能触发后载入（上游通用上限 `< 500` 行；**Mio 仓库 L0 门禁从严要求 `<= 120` 行**，超出部分一律拆入 `references/` 并给出清晰路由指引）；
3. **随包资源层**：按需读取或直接执行（行数不限；上游建议 `> 300` 行加目录，**Mio 规范从严要求 `references/*.md` 超过 `100` 行必须在顶部附 GFM 锚点目录 TOC**）。

**多域组织模式**：当单个技能覆盖多个平台/框架变体时，主干只写通用流与选择路由，变体细则平铺到 `references/`（如 `aws.md` / `gcp.md` / `azure.md`），让模型只读取命中的那一份。

#### C. 无意外安全原则与写作风格

- **无意外原则（Principle of Lack of Surprise）**：技能绝不得包含恶意代码、漏洞利用或任何危害系统安全的内容；其真实行为绝不能违背描述让用户意外，拒绝创建误导、越权或数据外泄类技能。
- **写作范式**：
  - 优先使用祈使句；
  - 明确输出模板（例如用代码块给出固定章节骨架）；
  - 附带具象正反例（`Example 1: Input / Output`）；
  - **讲清“为什么（Explain the Why）”取代咆哮体 `MUST`/`NEVER`**：善用心智理论（theory of mind）解释约束背后的工程原因，让指令具备跨场景泛化能力而非绑死在两三个特例上；初稿写完后换双“新鲜眼睛”通读删改一轮。

### 1.4 编写首批 2–3 道真实测试考题

初稿完成后，拟定 **2–3 道真实用户会随口输入**的测试提示词，发给用户确认后立刻开跑。先只存提示词到 `evals/evals.json`，**断言留到子代理后台运行期间再起草**，避免白等墙钟时间：

```json
{
  "skill_name": "example-skill",
  "evals": [
    {
      "id": 1,
      "prompt": "用户真实任务提示词",
      "expected_output": "预期结果的自然语言描述",
      "files": []
    }
  ]
}
```

---

## 二、技能评测运行、人工复核与迭代改进闭环

### 2.1 工作区目录组织与 Step 1–5 连续执行链

在技能目录同级创建 `<skill-name>-workspace/`，按需逐轮创建 `iteration-<N>/eval-<descriptive-name>/{with_skill,without_skill|old_skill}/outputs/`（不要一次预先铺满空目录）。以下 5 步作为连续流水线一气呵成：

#### Step 1：同一回合同时派发“带技能组”与“基线对照组”

为每道考题在**同一回合**并行启动两个独立子代理，确保同步完工：
- **With-skill 组**：传入技能路径、考题 Prompt、输入文件、以及明确的输出保存目录 `<workspace>/iteration-<N>/eval-<name>/with_skill/outputs/`；
- **Baseline 对照组**：
  - **新建技能**：不挂任何技能，输出保存到 `without_skill/outputs/`；
  - **优化既有技能**：动手编辑前先完整快照旧版技能到 `<workspace>/skill-snapshot/`，基线子代理指向该快照，输出保存到 `old_skill/outputs/`。
- 为每道题写入 `eval_metadata.json`（用语义化名称而非冰冷的 `eval-0`，`assertions` 暂为空数组；每轮若有新增或改动考题必须重新落盘，勿假定沿用上轮元数据）：
  ```json
  {
    "eval_id": 0,
    "eval_name": "descriptive-name-here",
    "prompt": "The user's task prompt",
    "assertions": []
  }
  ```

#### Step 2：在运行进行期间并行起草定量断言

利用等待窗口起草客观可验证、名称自解释的定量断言并向用户说明：
- 好的断言应让读者扫一眼 Benchmark 视图就能立刻明白测了什么；
- 主观创意/写作审美类技能更适合定性评审，切勿硬造僵化断言；
- 断言敲定后同步写回 `eval_metadata.json` 与 `evals/evals.json`。

#### Step 3：随任务完成即时捕获 `timing.json`

子代理完成通知中携带的 `total_tokens` 与 `duration_ms` 往往不会自动持久化到其他位置——**每收到一条完成通知必须立刻落盘到对应运行目录的 `timing.json`**，切勿攒到最后批量处理：

```json
{
  "total_tokens": 84852,
  "duration_ms": 23332,
  "total_duration_seconds": 23.3
}
```

#### Step 4：判分、聚合、分析师扫盲与启动人工复核视图

全部运行结束后依次执行：
1. **逐运行判分（Grade）**：派发 Grader 子代理（遵循本文 [第四章](#四grader-判分官子代理协议gradermd-全量)）将结果写入各运行目录 `grading.json`。**`expectations` 数组必须严格使用 `text`、`passed`、`evidence` 三个字段名**；能用确定性脚本核验的断言直接跑脚本，比肉眼更准且跨轮可复用；
2. **聚合基准（Aggregate）**：运行聚合脚本生成 `benchmark.json` 与 `benchmark.md`（包含各配置的 `pass_rate`、耗时、Token 的均值 ± 标准差及差值；每个 `with_skill` 排在对应基线之前）：
   ```powershell
   python -m scripts.aggregate_benchmark <workspace>\iteration-<N> --skill-name <name>
   ```
3. **基准分析师复核（Analyst Pass）**：遵循 [6.2 节](#62-模式-b跨轮次基准结果模式洞察6-步流程--dodo-not) 挖出汇总均值掩盖的模式——如“双组恒过无区分度的水断言”、高方差抖动考题与时间/Token 代价权衡；
4. **启动交互式 Review Viewer（先给人看，再自己改）**：同时呈递定性产物（Outputs 标签页：Prompt、内联渲染产物、上轮产物折叠对比、正式评分折叠区、自动保存的反馈框及上轮反馈）与定量基准（Benchmark 标签页）。第 2 轮起传入 `--previous-workspace` 展示前后演进；无图形界面的无头环境使用 `--static <output_path>` 生成离线单文件 HTML，待用户点“Submit All Reviews”下载 `feedback.json` 后拷回工作区（复用既有 `generate_review.py`，无需手写自定义 HTML）。**铁律：务必在自己动手复盘修改之前，第一时间把 Viewer 交到人类评审者眼前。**
   ```powershell
   # 交互式浏览器模式（第 2 轮起追加 --previous-workspace <workspace>\iteration-<N-1>）
   Start-Process python -ArgumentList "<skill-creator-path>\eval-viewer\generate_review.py", "<workspace>\iteration-<N>", "--skill-name", "<name>", "--benchmark", "<workspace>\iteration-<N>\benchmark.json"
   # 无头/静态 HTML 模式
   python <skill-creator-path>\eval-viewer\generate_review.py <workspace>\iteration-<N> --skill-name <name> --benchmark <workspace>\iteration-<N>\benchmark.json --static <output_path.html>
   ```

#### Step 5：读取 `feedback.json` 并清理后台视图进程

用户完成评审后读取 `feedback.json`：

```json
{
  "reviews": [
    {"run_id": "eval-0-with_skill", "feedback": "the chart is missing axis labels", "timestamp": "..."},
    {"run_id": "eval-1-with_skill", "feedback": "", "timestamp": "..."},
    {"run_id": "eval-2-with_skill", "feedback": "perfect, love this", "timestamp": "..."}
  ],
  "status": "complete"
}
```

空反馈代表用户认可该条结果；聚焦有具体抱怨的用例，随后及时结束后台 Viewer 进程。

### 2.2 改进技能的四大思维原则与停止条件

1. **从具体反馈中泛化，严防过拟合**：几道考题只是快速迭代的探针，真正的技能将被执行成千上万次。切忌为讨好某道考题打零碎补丁或堆叠窒息式 `MUST` 禁令；遇到顽固问题时，尝试换个心智隐喻或推荐更顺手的工作流模式；
2. **精简提示词，必读完整轨迹**：不要只看最终产物——通读执行轨迹，一旦发现某段指令让模型绕远路做了大量无用功，果断删掉并复测；
3. **反复解释“为什么”**：满屏全大写的 `ALWAYS` / `NEVER` 或僵化模板都是黄色警报；尽量用逻辑因果说服模型理解重要性，既强大又具泛化力；
4. **把跨考题重复编写的脚本沉淀进 `scripts/`**：若 3 道考题里子代理都不约而同手写了类似的辅助脚本（如 `create_docx.py` / `build_chart.py`），这是强烈信号——一次性写好放进技能的 `scripts/` 并在 `SKILL.md` 里引导调用，省去未来每次重复造轮子。

**迭代循环停止条件**（满足任一即止）：
- 用户明确表示满意；
- 本轮全部用例反馈均为空（一切正常）；
- 连续迭代已无实质指标提升。

> 需要更严格地评判“新版究竟有没有比旧版更好”时，启用可选的 **三角色双盲比较流程**（见本文第五、六章）。

### 2.3 不同宿主环境适配与更新既有技能规范

- **无子代理的单会话环境**：无法并行跑对照组时，依次亲自按 `SKILL.md` 完成每道测试题作为冒烟校验，跳过无意义的基线定量基准与双盲比较，直接在对话中逐题展示 Prompt 与产物收集人工定性反馈；
- **无头/受限终端环境**：若并发超时严重可退化为串行运行考题；Viewer 改用 `--static` 输出独立 HTML；Description 优化待技能主体经用户认可后再最后运行；
- **更新既有已安装技能 3 条纪律**：
  1. **严守原名称不变**：保持原目录名与 frontmatter `name` 原封不动（如 `research-helper` 严禁改成 `research-helper-v2`）；
  2. **先拷到可写暂存目录再编辑**（已安装路径可能只读）；
  3. **打包前先在临时目录暂存**再拷回输出目录，避免原地写权限失败。

---

## 三、Description 触发精准度优化（20-Query 协议）

### 3.1 生成 20 条真实触发评测集（正例 + 棘手近邻负例）

`SKILL.md` frontmatter 中的 `description` 决定 Agent 是否会主动调用技能。生成 **20 条**贴近真实用户的查询 JSON：

```json
[
  {"query": "真实用户口语/具象上下文请求", "should_trigger": true},
  {"query": "共享关键词但不应触发的近邻负例", "should_trigger": false}
]
```

编写高质量查询的 4 条黄金标准：
1. **极度具象与真实**：带文件路径、个人工作背景、列名/字段、公司名/URL、偶尔带小写、缩写或轻度口语拼写，长短错落，聚焦边界情况而非送分题：
   - 劣质反例：`"Format this data"`、`"Extract text from PDF"`、`"Create a chart"`
   - 优质正例：`"ok so my boss just sent me this xlsx file (its in my downloads, called something like 'Q4 sales final FINAL v2.xlsx') and she wants me to add a column that shows the profit margin as a percentage. The revenue is in column C and costs are in column D i think"`
2. **8–10 条 `should_trigger` 正例**：覆盖同一意图的正式/口语多种表述、**未点名技能名或文件类型但明显需要该技能的场景**、冷门用法，以及与其他技能存在竞争但本技能应胜出的场景；
3. **8–10 条 `should_not_trigger` 棘手近邻负例（Near-Miss）**：最有价值的负例是**共享关键词或概念、但实际需要别的工具/流程**的邻近请求（歧义表述、表面擦边但上下文不适用）；
4. **严禁拿毫无关系的送分负例充数**：给 PDF 技能写“帮我写个斐波那契函数”作为负例毫无测试价值。

### 3.2 人工签核与自动化 60/40 训练/测试闭环

1. **人工签核评测集**：读取交互 HTML 模板 `assets/eval_review.html`，依次替换三个占位符后写入临时文件在浏览器打开供用户审校、增删或翻转 `should_trigger` 标记并导出定稿（烂评测集必然炼出烂描述）：
   - `__EVAL_DATA_PLACEHOLDER__` → 评测条目 JSON 数组（不加引号，直接作为 JS 变量赋值）；
   - `__SKILL_NAME_PLACEHOLDER__` → 技能名称；
   - `__SKILL_DESCRIPTION_PLACEHOLDER__` → 技能当前 `description`；
   - 用户点击 `"Export Eval Set"` 后会下载至下载目录的 `eval_set.json`（存在多个历史导出时取最新序号版本如 `eval_set (1).json`）。
2. **后台运行优化闭环**：将定稿评测集存入工作区，使用**当前会话实际驱动的模型 ID** 执行自动化循环（最多 5 轮），并定期汇报迭代进度与得分：
   ```powershell
   python -m scripts.run_loop `
     --eval-set <path-to-trigger-eval.json> `
     --skill-path <path-to-skill> `
     --model <model-id-powering-this-session> `
     --max-iterations 5 `
     --verbose
   ```
   - 自动将 20 条评测集按 **60% 训练集 / 40% 留出测试集（held-out test）** 切分；
   - 每条查询独立运行 **3 次** 以测得可靠触发率；
   - 依据训练集失败案例生成候选新描述，并在训练集与留出测试集上双双复测；
   - **防过拟合选优**：最终输出的 `best_description` **严格按留出测试集得分（test score）而非训练集得分**选出，并输出逐轮对比 HTML 报告。
3. **打包交付（如宿主支持文件呈递）**：
   ```powershell
   python -m scripts.package_skill <path-to-skill-folder>
   ```

### 3.3 理解技能触发机理与结果应用

- **为什么简单一步查询测不出好坏**：Agent 只在任务足够复杂、多步或专业，靠基础内置工具无法轻松一击搞定时，才会去翻阅技能列表并触发对应技能；像“读取文件 X”这种单步小任务，即便 `description` 写得再完美也常不会触发技能。因此每条评测查询都必须具备**实质性多步复杂度**；
- **应用结果**：将胜出的 `best_description` 写回 `SKILL.md` frontmatter，并向用户展示修改前后的描述对照与测试集得分变化。

---

## 四、Grader 判分官子代理协议（`grader.md` 全量）

### 4.1 双重职责、输入与 8 步标准流程

Grader 承担**双重职责**：
1. 审查执行轨迹与真实输出文件，逐条给出有据可查的 PASS/FAIL 判定；
2. **审视并批判评测断言本身**：在弱断言上拿满分比不测更危险（制造虚假信心）——一旦发现轻易混过的空断言或漏检的关键结果，必须点破。

**输入参数**：`expectations`（待评预期清单）、`transcript_path`（执行轨迹文件路径）、`outputs_dir`（产物目录路径）。

**8 步标准流程**：
1. **通读完整轨迹**：完整阅读轨迹文件，记录原考题、执行步骤、最终结果及全部报错；
2. **直接验看真实产物文件**：列举并打开 `outputs_dir` 内所有相关文件；非纯文本产物必须使用对应检视工具实查——**绝不轻信执行者在轨迹里自称产出了什么**；
3. **逐条评估预期断言**：在轨迹与产物中检索确凿证据，判 PASS 或 FAIL，并引用精确原文或观测描述；
4. **抽取并核验隐含宣称（Claims Verification）**：主动从轨迹与产物中抽取未写在预期里的隐含宣称并核真——包括**事实宣称（factual**，如“表单有 12 个字段”）、**过程宣称（process**，如“使用某脚本填充”）与**质量宣称（quality**，如“所有必填项已正确填完”）；无法核实的宣称显式标为未核实；
5. **查阅执行者笔记（`user_notes.md`）**：若存在 `{outputs_dir}/user_notes.md`，提取其中记录的不确定项、人工复核提示与绕路方案（即便所有断言通过，此处也常藏隐患）；
6. **批判改进评测集（Critique the Evals）**：仅在存在清晰缺口时提出高含金量建议——例如“明显错误的产物也能混过的表面断言”、“观察到重要好/坏结果却无任何断言覆盖”、“现有产物根本无法核验的悬空断言”；保持高门槛，不做琐碎吹毛求疵；
7. **写入 `{outputs_dir}/../grading.json`**；
8. **并入执行指标与耗时**：若存在 `{outputs_dir}/metrics.json` 与 `{outputs_dir}/../timing.json`，读取并并入最终判分 JSON。

### 4.2 严格判分门槛、完整 `grading.json` Schema 与准则

- **判 PASS 条件**：轨迹或产物清晰证实预期成立、能引用具体证据、且证据反映**真实实质完成**（例如文件不仅存在且内容正确，而非只对了文件名）；
- **判 FAIL 条件**：无证据、证据矛盾、信息不足无法核验、仅表面合规但底层产出错误/残缺，或纯属巧合撞对而非真正完成任务；
- **存疑从严**：举证责任在预期一方，拿不准一律判 FAIL；**严禁给部分得分（No partial credit）**。

**标准 `grading.json` 输出 Schema**：

```json
{
  "expectations": [
    {
      "text": "The output includes the name 'John Smith'",
      "passed": true,
      "evidence": "Found in transcript Step 3: 'Extracted names: John Smith, Sarah Johnson'"
    },
    {
      "text": "The spreadsheet has a SUM formula in cell B10",
      "passed": false,
      "evidence": "No spreadsheet was created. The output was a text file."
    }
  ],
  "summary": {
    "passed": 1,
    "failed": 1,
    "total": 2,
    "pass_rate": 0.50
  },
  "execution_metrics": {
    "tool_calls": { "Read": 5, "Write": 2, "Bash": 8 },
    "total_tool_calls": 15,
    "total_steps": 6,
    "errors_encountered": 0,
    "output_chars": 12450,
    "transcript_chars": 3200
  },
  "timing": {
    "executor_duration_seconds": 165.0,
    "grader_duration_seconds": 26.0,
    "total_duration_seconds": 191.0
  },
  "claims": [
    {
      "claim": "The form has 12 fillable fields",
      "type": "factual",
      "verified": true,
      "evidence": "Counted 12 fields in field_info.json"
    },
    {
      "claim": "All required fields were populated",
      "type": "quality",
      "verified": false,
      "evidence": "Reference section was left blank despite data being available"
    }
  ],
  "user_notes_summary": {
    "uncertainties": ["Used 2023 data, may be stale"],
    "needs_review": [],
    "workarounds": ["Fell back to text overlay for non-fillable fields"]
  },
  "eval_feedback": {
    "suggestions": [
      {
        "assertion": "The output includes the name 'John Smith'",
        "reason": "幻觉文档顺口提到该名字也会通过——应核验其作为主联系人且电话邮箱与输入一致"
      },
      {
        "reason": "没有任何断言核对提取出的电话号码是否匹配输入——产物中存在漏抓的错号"
      }
    ],
    "overall": "现有断言只测存在性不测正确性，建议补充内容比对核验。"
  }
}
```

**6 条执行准则**：客观重证（不脑补）、具体引用原文、轨迹与产物双查、对每条预期一视同仁、写清失败证据缺口、非黑即白零部分分。

---

## 五、Blind Comparator 双盲裁判子代理协议（`comparator.md` 全量）

### 5.1 角色定位、输入与 7 步双盲评判流程

Blind Comparator 在**完全不知道哪份产物来自哪个技能版本**的前提下，纯粹依据任务完成度与产物质量评判匿名产物 **A** 与 **B**，彻底消除版本先入为主偏差。

**输入参数**：`output_a_path`、`output_b_path`、`eval_prompt`、可选 `expectations`。

**7 步评判流程**：
1. **完整检视 A 与 B 两份产物**（若为目录则检视其中全部相关文件），记录类型、结构与内容；
2. **吃透原始任务需求**：明确应产出什么、哪些质量维度最关键、好坏产物的分水岭在哪里；
3. **为当前任务动态定制二维评分 Rubric**（内容维度 + 结构维度）；
4. **按 Rubric 逐项打分（1–5 分制）**：计算各维度均值（`content_score`、`structure_score`），并将综合均分映射到 **1–10 分制**（`overall_score`）；
5. **（若提供了 `expectations`）核查断言通过率**：分别统计 A 与 B 的通过率，但**仅作次要佐证，不替代整体质量主判断**；
6. **果断裁决胜者（优先级从高到低）**：
   - **第一优先**：Rubric 综合总分（内容 + 结构）；
   - **第二优先**：断言通过率（若适用）；
   - **平局规则（Tiebreaker）**：仅在真正势均力敌时才判 `TIE`——平局应当极少出现；
7. **写入 `comparison.json`**。

### 5.2 二维评分 Rubric、完整 `comparison.json` Schema 与反偏见准则

**默认二维 Rubric（须按任务类型动态特化，如 PDF 表单改用“字段对齐/文本可读性/数据落位”，文档改用“章节结构/标题层级/段落流畅度”，数据产物改用“Schema 正确性/数据类型/完整性”）**：

| 内容维度（Content） | 1 分（差） | 3 分（可接受） | 5 分（优秀） |
|---|---|---|---|
| 正确性（Correctness） | 存在重大错误 | 存在轻微瑕疵 | 完全正确 |
| 完整性（Completeness） | 缺失核心要素 | 基本完整 | 全部要素齐备 |
| 准确性（Accuracy） | 显著失真/偏差 | 轻微误差 | 通篇精准无误 |

| 结构维度（Structure） | 1 分（差） | 3 分（可接受） | 5 分（优秀） |
|---|---|---|---|
| 组织逻辑（Organization） | 混乱无序 | 组织基本合理 | 结构清晰合乎逻辑 |
| 格式规范（Formatting） | 错乱或破损 | 大体一致 | 专业整洁打磨到位 |
| 可用性（Usability） | 难以上手使用 | 费力可用 | 开箱即用顺手 |

**标准 `comparison.json` 输出 Schema**（未提供 `expectations` 时彻底省略 `expectation_results` 字段）：

```json
{
  "winner": "A",
  "reasoning": "Output A 提供完整方案且格式规范、字段齐全；Output B 缺失日期字段且格式前后不一。",
  "rubric": {
    "A": {
      "content": { "correctness": 5, "completeness": 5, "accuracy": 4 },
      "structure": { "organization": 4, "formatting": 5, "usability": 4 },
      "content_score": 4.7,
      "structure_score": 4.3,
      "overall_score": 9.0
    },
    "B": {
      "content": { "correctness": 3, "completeness": 2, "accuracy": 3 },
      "structure": { "organization": 3, "formatting": 2, "usability": 3 },
      "content_score": 2.7,
      "structure_score": 2.7,
      "overall_score": 5.4
    }
  },
  "output_quality": {
    "A": {
      "score": 9,
      "strengths": ["Complete solution", "Well-formatted", "All fields present"],
      "weaknesses": ["Minor style inconsistency in header"]
    },
    "B": {
      "score": 5,
      "strengths": ["Readable output", "Correct basic structure"],
      "weaknesses": ["Missing date field", "Formatting inconsistencies", "Partial data extraction"]
    }
  },
  "expectation_results": {
    "A": {
      "passed": 4,
      "total": 5,
      "pass_rate": 0.80,
      "details": [
        {"text": "Output includes name", "passed": true},
        {"text": "Contains signature", "passed": false}
      ]
    },
    "B": {
      "passed": 3,
      "total": 5,
      "pass_rate": 0.60,
      "details": [
        {"text": "Output includes name", "passed": true},
        {"text": "Contains signature", "passed": false}
      ]
    }
  }
}
```

**7 条反偏见铁律**：严守盲态（绝不试图反推谁是哪个技能）、优缺点必举具体实例、果断判胜负、整体任务质量高于机械断言分、客观重正确与完整（不因个人文风偏好偏袒）、推理说清裁决依据、处理极端平手（两者皆败选败得更轻者，两者皆优选择优出一线者）。

---

## 六、Post-hoc Analyzer 事后归因官与基准分析师协议（`analyzer.md` 全量）

### 6.1 模式 A：双盲解封与胜负归因（8 步流程 + JSON 协议）

在 Blind Comparator 锁定胜者之后，Post-hoc Analyzer 执行“解盲”，对照双方技能全文与完整轨迹提炼可落地的技能改进处方。

**输入参数**：`winner`（`"A"`/`"B"`）、`winner_skill_path`、`winner_transcript_path`、`loser_skill_path`、`loser_transcript_path`、`comparison_result_path`、`output_path`。

**8 步解盲归因流程**：
1. **读双盲裁决**：明确胜方、理由与各项得分，抓清裁判最看重什么；
2. **并排通读双版本技能**：读双方 `SKILL.md` 及关键 `references/`，识别结构差异（指令清晰与具体度、脚本/工具使用模式、示例覆盖度、边界处理）；
3. **并排通读双方执行轨迹**：对比指令遵循紧密程度、工具调用差异、败方偏离最优解的分岔点、以及出错与恢复行为；
4. **评估指令遵循度（1–10 分）**：逐方核查是否遵守显式指令、是否用上随包脚本/工具、有无错失技能里的关键指引、有无擅自添加无用步骤；
5. **定位胜方优势**：引用技能条款与轨迹原文，查明胜在更清晰的步骤、更好的校验脚本、更全的边界示例还是更好的错误回退指引；
6. **定位败方软肋**：查清是指令模糊、缺脚本被迫临场乱写、边界漏覆盖还是缺乏错误处理；
7. **生成按影响力排序的改进建议**：聚焦“改了就能反转胜负”的具体动作；
8. **写入结构化归因 JSON 到 `{output_path}`**。

**标准归因 JSON Schema**：

```json
{
  "comparison_summary": {
    "winner": "A",
    "winner_skill": "path/to/winner/skill",
    "loser_skill": "path/to/loser/skill",
    "comparator_reasoning": "裁判选择胜方的核心理由摘要"
  },
  "winner_strengths": [
    "Clear step-by-step instructions for handling multi-page documents",
    "Included validation script that caught formatting errors",
    "Explicit guidance on fallback behavior when OCR fails"
  ],
  "loser_weaknesses": [
    "Vague instruction 'process the document appropriately' led to inconsistent behavior",
    "No script for validation, agent had to improvise and made errors",
    "No guidance on OCR failure, agent gave up instead of trying alternatives"
  ],
  "instruction_following": {
    "winner": { "score": 9, "issues": ["Minor: skipped optional logging step"] },
    "loser": {
      "score": 6,
      "issues": [
        "Did not use the skill's formatting template",
        "Invented own approach instead of following step 3",
        "Missed the 'always validate output' instruction"
      ]
    }
  },
  "improvement_suggestions": [
    {
      "priority": "high",
      "category": "instructions",
      "suggestion": "Replace 'process the document appropriately' with explicit steps: 1) Extract text, 2) Identify sections, 3) Format per template",
      "expected_impact": "Eliminates ambiguity that caused inconsistent behavior"
    },
    {
      "priority": "high",
      "category": "tools",
      "suggestion": "Add validate_output.py script similar to winner skill's validation approach",
      "expected_impact": "Catches formatting errors before final output"
    },
    {
      "priority": "medium",
      "category": "error_handling",
      "suggestion": "Add fallback instructions when OCR fails: 1) different resolution, 2) image preprocessing, 3) manual extraction",
      "expected_impact": "Prevents early failure on difficult documents"
    }
  ],
  "transcript_insights": {
    "winner_execution_pattern": "Read skill -> Followed 5-step process -> Used validation script -> Fixed 2 issues -> Produced output",
    "loser_execution_pattern": "Read skill -> Unclear on approach -> Tried 3 different methods -> No validation -> Output had errors"
  }
}
```

**建议分类字典（6 类）与优先级（3 档）**：

| `category` | 含义 | `priority` 标尺 |
|---|---|---|
| `instructions` | 技能文字指令修改 | **`high`**：大概率能扭转本次对比胜负 |
| `tools` | 新增或改造脚本、模板、工具 | **`medium`**：显著提升质量但未必单独扭转胜负 |
| `examples` | 补充输入/输出正反例 | **`low`**：锦上添花的边际改善 |
| `error_handling` | 异常与回退指引 | — |
| `structure` | 技能目录与内容重组 | — |
| `references` | 外部文档或参考手册增补 | — |

**7 条归因准则**：引原文不泛泛而谈、建议具体可执行、聚焦改技能而非苛责模型、按影响排序、验证真实因果（区分“确实导致输”与“偶然伴随”）、保持客观、兼顾跨考题泛化价值。

### 6.2 模式 B：跨轮次基准结果模式洞察（6 步流程 + DO/DO NOT）

对 `benchmark.json` 做跨轮次聚合审视时，分析师的职责是**浮现统计均值掩盖的模式与异常**，**而非**提出技能修改建议。

**输入参数**：`benchmark_data_path`、`skill_path`、`output_path`（输出为 JSON 字符串数组）。

**6 步洞察流程**：
1. **通读基准数据**：核清测试配置（`with_skill` vs `without_skill`）与已算出的 `run_summary` 聚合数；
2. **逐断言 5 类行为分类**：
   - 双组**恒过** → 可能缺乏区分度，无法衡量技能价值；
   - 双组**恒挂** → 断言可能写坏，或超出能力边界；
   - **有技能恒过、无技能恒挂** → 技能价值铁证；
   - **有技能恒挂、无技能恒过** → 技能可能在帮倒忙；
   - **高波动** → 抖动断言或强随机行为；
3. **跨考题模式分析**：识别哪类考题系统性偏难/偏易、哪些方差巨大、哪些结果反直觉；
4. **资源与耗时指标分析**：检查 `time_seconds`、`tokens`、`tool_calls`——技能是否显著拖慢耗时、资源方差是否异常、是否存在拉偏均值的离群运行；
5. **输出基于数据的自由洞察条目**（每条紧扣具体考题/断言/轮次），示例：
   - `"Assertion 'Output is a PDF file' passes 100% in both configurations - may not differentiate skill value"`
   - `"Eval 3 shows high variance (50% ± 40%) - run 2 had an unusual failure that may be flaky"`
   - `"Without-skill runs consistently fail on table extraction expectations (0% pass rate)"`
   - `"Skill adds 13s average execution time but improves pass rate by 50%"`
   - `"Token usage is 80% higher with skill, primarily due to script output parsing"`
   - `"All 3 without-skill runs for eval 1 produced empty output"`
6. **将字符串数组写入 `{output_path}`**。

**严格边界（DO / DO NOT）**：
- **DO**：只报数据里观测到的事实、精确点名考题/断言/轮次、挖出均值隐藏的异象、提供解读数字所需上下文；
- **DO NOT**：绝不在基准分析阶段提技能改写建议（留给改进环节）、不做主观好坏评判、无证据不猜测原因、不机械复读 `run_summary` 里已有的汇总数字。
