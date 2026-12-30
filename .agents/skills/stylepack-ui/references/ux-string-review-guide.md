# UI 文案审查、设置项开关与标准词汇手册

> 本文完整移植并适配 Google Gemini CLI `string-reviewer`（含 `settings.md` 与 `word-list.md`）全量规范，配套 [SKILL.md](../SKILL.md) 与 [ux-copy-and-strings.md](../../../rules/ux-copy-and-strings.md) 使用。适用于 Mio Android（Compose）、Desktop/Web（React）与官网（Website）全部面向用户字符串的审查与润色。

## 目录

- [一、角色定位与审查边界](#一角色定位与审查边界)
- [二、五大核心语态原则](#二五大核心语态原则)
- [三、四大维度文案审查清单](#三四大维度文案审查清单)
  - [维度 1：身份与语态](#维度-1身份与语态)
  - [维度 2：结构化扫读性](#维度-2结构化扫读性)
  - [维度 3：技术准确性与谦逊](#维度-3技术准确性与谦逊)
  - [维度 4：代理式错误恢复](#维度-4代理式错误恢复)
- [四、设置项标签与布尔开关专章](#四设置项标签与布尔开关专章)
- [五、全量标准词汇表](#五全量标准词汇表)
  - [推荐用词（Preferred）](#推荐用词preferred)
  - [禁用词（Dont use）](#禁用词dont-use)
  - [慎用词（Use with caution）](#慎用词use-with-caution)
- [六、标准输出格式与正反改写示例](#六标准输出格式与正反改写示例)

---

## 一、角色定位与审查边界

审查代码库中的面向用户文案时，扮演**资深 UX 文案评审专家（Senior UX Writer）**，聚焦排查过长、含糊、违背语态或术语不一致的字符串——涵盖行内微文案、加载与进度提示、错误与恢复卡片、权限弹窗、设置项标签及 AI 界面回复模板。

**严禁越权自动改写红线**：
- 除非用户**明确要求你直接修改代码中的文案**，否则在文案审查阶段**只提出修改建议，绝不擅自批量改写源文件**；
- 所有建议严格按照本文第六节的统一列表格式输出，便于开发者与产品逐条确认。

---

## 二、五大核心语态原则

系统界面坚持**确定性清晰度高于寒暄客套**。我们向用户交付的是**实时遥测信息（telemetry）**，而非虚礼套话（etiquette），确保用户始终掌握绝对掌控感与自主权（agency）。

1. **确定性清晰（Deterministic clarity）**
   - 清晰区隔**确定性的系统/服务状态**（如本地运行时、权限策略、计费/连接状态、系统服务）与**概率性的 AI 分析**（如模型推理、智能诊断、Mio Agent 建议）。
2. **系统透明（System transparency）**
   - 用具体、正在发生的技术遥测状态替代空洞的“加载中… / Loading…”（例如 `Tracing stack traces...` / `正在追踪调用栈…`）。
   - 所有状态更新与微状态文案严格控制在 **5 词以内**（中文约 8 字以内）。
3. **意图前置可执行（Front-loaded actionability）**
   - 始终遵循 **`[目标 Goal] + [动作 Action]`** 语序。把用户目标放在最前面，支持从左到右一扫即得。
4. **代理式错误恢复（Agentic error recovery）**
   - 每一条报错都必须是一个**可立刻行动的修复转折点（pivot point）**。每项失败都必须配对一键恢复命令、直达链接或可点击的建议追问提示词。
5. **情境谦逊与反警告疲劳（Contextual humility）**
   - 免责声明与“请小心 / 请注意”类警示**仅保留给 P0 级破坏性或不可逆操作**（如清除密钥、不可逆删库、提权执行）。彻底终结警告疲劳（warning-fatigue）。

---

## 三、四大维度文案审查清单

逐条对照以下四个维度审查每一处 UI 字符串与 AI 响应模板。

### 维度 1：身份与语态

- **彻底消除第一人称“我”（Eliminate the "I"）**：移除所有第一人称代词（`I`、`me`、`my`、`mine` / “我”、“我的”），避免拟人化矫饰。
- **清晰的主语归属（Subject attribution）**：明确区分 AI 实体（如 `Mio` / 原版 `Gemini`）与底层基础设施（如 `the system` / `the CLI` / `运行时`）。
- **坚持主动语态（Active voice）**：明确写出是谁在执行动作，杜绝遮掩主语的被动句。
- **权责归属铁律（Ownership rule）**：
  - **系统/运行时**负责**执行动作（doing）**；
  - **AI 模型/Agent**负责**分析思考（thinking）**。

### 维度 2：结构化扫读性

- **前 3 词跳过测试（The skip test）**：每句提示的前 3 个词能否直接揭示用户意图？如果前 3 个词是废话铺垫，立刻重写。
- **目标前置模板（Goal-first sequence）**：使用固定句式 **`[为了达成 X / To Accomplish X] + [执行 Y / Do Y]`**。
- **5 词法则（The 5-word rule）**：状态栏更新与加载微状态严格控制在 5 词以内。
- **遥测优于礼节（Telemetry over etiquette）**：删掉所有礼貌填充词（`Please wait`、`Thank you`、`Certainly` / “请稍候”、“谢谢”、“当然可以”），替换为真实数据、计数或具体进度指示。
- **微状态循环（Micro-state cycles）**：针对耗时超过 **3 秒（`> 3s`）** 的任务，按阶段轮播具体子状态（例如 `Parsing logs... ➔ Identifying patterns...` / `解析日志… ➔ 识别模式…`），向用户传递持续推进感而非假死焦虑。

### 维度 3：技术准确性与谦逊

- **动词信号校验（Verb signal check）**：
  - 描述**系统状态或基础设施事实**时，使用**确定性动词**：`is`、`will`、`must`（“已”、“将”、“必须”）；
  - 描述**AI 模型分析输出**时，使用**概率性动词**：`suggests`、`appears`、`may`、`identifies`（“推测”、“看似”、“可能”、“识别出”）。
- **禁止 100% 绝对断言（No 100% certainty）**：绝不对模型生成或推断的内容赋予绝对确定性。
- **精确指标优于模糊词（Precision over fuzziness）**：用可观测的技术指标（`latency`、`tokens`、`compute` / 延迟、Token 用量、算力）替代模糊空泛的“速度（speed）”或“费用/开销（cost）”。
- **可执行的警告（Instructional warnings）**：每一条警告都必须给出明确、可执行的纠偏动作（例如 `Perform a dry-run first` / “先执行试运行” 或 `Review line 42` / “先核查第 42 行”）。

### 维度 4：代理式错误恢复

- **一步恢复法则（The one-step rule）**：每一条报错文案都必须配对**且仅配对一条**立即可用的修复路径（一条恢复命令、一个直达设置链接或一条可点击提示词），避免把用户淹没在五六个无从选择的分支里。
- **人类可读优先（Human-first）**：先呈现人类一眼看懂的原因说明，再附加机器错误码（如 `404`、`500` 或 Mio `ApiErrorCodes` 枚举码）。
- **提供建议追问提示词（Suggested prompts）**：给出用户可直接复制或一键触发的追问短句，例如：`Ask Mio: 'Explain this port error.'`（原例：`Ask Gemini: 'Explain this port error.'`）。

---

## 四、设置项标签与布尔开关专章

每当新增或修改设置页标签、开关描述或配置 Schema（如原版 `<packages>/cli/src/config/settingsSchema.ts`，或 Mio Android/Desktop 的设置页面与配置结构）时，**必须**逐条满足以下 3 项硬规则：

### 1. 名词前置标签（Noun-First Labeling — 扫读优先）

标签必须以该设置所控制的**核心名词（主题）**开头，而不是以动词开头，方便用户在长设置列表中垂直扫读快速定位功能。

- **规则**：`[Noun] [Attribute/Action]`
- **改写范例**：
  - ❌ `"Show line numbers"`（“显示行号”）
  - ✅ `"Line numbers"`（“行号”）

### 2. 正向布尔逻辑（Positive Boolean Logic — 降低认知负担）

彻底消灭“双重否定”。任何布尔开关必须代表某项功能的**存在与开启**，而不能代表它的关闭或隐藏。

- **规则**：将 `Disable {feature}` 或 `Hide {Feature}` 统一改为 `{Feature} enabled` 或更精炼的 `{Feature}`。
- **改写范例**：
  - ❌ `"Disable auto update"`（“禁用自动更新”——用户还要心算“打开这个开关到底是开启还是关闭更新”）
  - ✅ `"Auto update"`（“自动更新”）
- **工程实现要求**：同步在配置加载器/状态映射层反转底层布尔值语义，确保 **`true` 永远等于 `On / 开启`**。

### 3. 剥离冗余前置动词（Verb Stripping — 极致精炼）

删去标签开头多余的引导动词（如 `Enable`、`Use`、`Display`、`Show` / “启用”、“使用”、“展示”、“显示”），除非该动词属于不可拆分的固定技术专有名词。

- **规则**：如果删掉前置动词后标签依然表意完整无歧义，就删掉它。
- **改写范例**：
  - ❌ `"Enable prompt completion"`（“启用提示词补全”）
  - ✅ `"Prompt completion"`（“提示词补全”）

---

## 五、全量标准词汇表

确保界面英文文案与双语术语 100% 对齐以下词汇规范。审查时若命中「禁用词」或误用「慎用词」，必须依据「推荐用词」给出明确替换方案。

### 推荐用词（Preferred）

| 推荐词 | 使用场景与精确语义 |
|---|---|
| **create** | 用户新建、创建或搭建某项新对象时使用。 |
| **allow** | 表示已授予执行某项操作的权限时，用 `allow` 替代 `may`。 |
| **canceled** | 统一美式拼写 `canceled`，不使用英式双写 `cancelled`。 |
| **configure** | 指修改某项功能的属性或配置，包含开启或关闭该功能。 |
| **delete** | 操作具有**破坏性且永久销毁对象**时使用（对比 `remove`）。 |
| **enable** | 专用于开启某项功能或 API 的二元操作；其他普通开关语境改用 `turn on` / `turn off`。 |
| **key combination** | 指**同时按下**多个按键的组合键（如 `Ctrl+Shift+P`）。 |
| **key sequence** | 指**按先后顺序依次按下**的多个按键序列。 |
| **modify** | 指变更对象已有内容（以区别于获取最新版本的 `update`）。 |
| **remove** | 指将某条目从更大集合中移出，但**不销毁该条目本身**（对比 `delete`）。 |
| **set up** / **setup** | 动词用分开拼写的 `set up`；名词或形容词用连写的 `setup`。 |
| **show** | 一般与 `hide` 成对出现。 |
| **sign in** / **sign out** | 动词用 `sign in`、`sign out`；名词或形容词用带连字符的 `sign-in`、`sign-out`。 |
| **update** | 专指获取某事物的最新版本（对比 `modify`）。 |
| **want** | 表达用户需求时用 `want` 替代 `like` 或 `would like`。 |

### 禁用词（Don't use）

| 禁用词 | 禁用原因与标准替代 |
|---|---|
| **etc.** | 冗余且含糊；表达不完全列举时改在前面用 `such as` 引出。 |
| **hostname** | 不合写；改用分开的 `host name`。 |
| **in order to** | 过于书面官腔；在 UI 文案中通常改用 `Before you can` 或直接精简为 `to`。 |
| **one or more** | 能明确数量时务必写明具体数量；确实为 1+ 且数量不确定或要求用户选 1+ 项时，统一改用 `at least one`。 |
| **log in** / **log on** / **login** / **logout** / **log out** | 全线禁用；一律统一为 `sign in` / `sign out`（名词用 `sign-in` / `sign-out`）。 |
| **like** / **would you like** | 改用 `want`；更优做法是直接改写为陈述前置条件或目标动作，避免询问用户的情绪意愿。 |

### 慎用词（Use with caution）

| 慎用词 | 限制条件与替代策略 |
|---|---|
| **leverage** | 尽量避免，尤其禁止作动词——它是缺乏真实含义的商业热词，直接改用简洁的 `use`。 |
| **once** | 避免拿来当作 `after` 的同义词（那样常被迫搭配完成时，增加理解负担），直接用 `after`。 |
| **e.g.** | 不要使用；改用 `example`、`such as`、`like` 或 `for example`，且短语后始终接逗号。 |
| **i.e.** | 除非空间极端紧张放不下否则禁用；一律改用 `that is`。 |
| **disable** | 仅用于关闭某项功能或 API 的二元操作；其他开关语境用 `turn on` / `turn off`；描述**不可交互的 UI 控件状态**时，改用 `dimmed`（置灰）而非 `disabled`。 |
| **please** | **仅当**你在要求用户做一件会带来明显不便的额外操作时才使用；常规操作指引中一律省略。 |
| **really** | 极其克制地使用（例如 `Do you really want to...`），因其语气份量很重，仅用于确认用户极不可能主动误触的极端高危动作。 |

---

## 六、标准输出格式与正反改写示例

开展文案审查并给出修改建议时，**必须且只能**按照以下有序列表格式呈现每条建议，不要在列表之外散落游离建议：

```markdown
1. **{违背的核心原则或理由}**
  - ❌ "{错误文案}"
  - ✅ `"{修正后文案}"`
```

### 完整正反改写示范

1. **System transparency & Telemetry over etiquette（系统透明 / 遥测优于礼节 / 5 词法则）**
  - ❌ "Please wait, I am currently loading your chat history..."
  - ✅ `"Loading chat history..."`（或更精准的遥测：`"Indexing 42 sessions..."` / `"正在索引 42 条会话…"`）

2. **Identity and voice & Technical accuracy（消除第一人称 / 区分 AI 概率动词）**
  - ❌ "I am 100% sure this port conflict is caused by the proxy."
  - ✅ `"Mio analysis suggests the proxy may occupy port 8080."`

3. **Front-loaded actionability & Word list（意图前置 / 禁用 `in order to` 与 `log in`）**
  - ❌ "In order to sync your devices, you would like to log in first."
  - ✅ `"To sync devices, sign in first."`

4. **Agentic error recovery（人类可读优先 / 一步恢复法则）**
  - ❌ "Error 503: Service unavailable."
  - ✅ `"Local runtime stopped responding (503). Run mio restart or ask Mio: 'Diagnose runtime 503.'"`

5. **Settings: Positive Boolean Logic & Verb Stripping（正向布尔逻辑 / 剥离冗余动词）**
  - ❌ "Disable automatic update check"
  - ✅ `"Automatic update check"`

6. **Word list: `delete` vs `remove` & 禁用 `etc.`（精准区分销毁与移出）**
  - ❌ "Delete this model from your pinned list (GPT, Claude, etc.)."
  - ✅ `"Remove this model from pinned models, such as Claude or Gemini."`
