# MCP 服务工程最佳实践与黑盒行为评估完整手册

> 本手册完整收录 Model Context Protocol（MCP）服务端设计的工程最佳实践（命名、响应格式、分页、传输选型、安全防线、工具注解、错误处理、测试与文档要求），以及零源码、静态、多跳的 10 题黑盒行为评估编制规范（13 条出题军规、6 条答案准则、5 步探查与 XML 考卷格式）与跨传输评估运行指南，并平滑衔接 Mio 的双下划线隔离、无状态单次请求实例与超长输出溢出策略。

## 目录

- [一、MCP 服务设计最佳实践（Best Practices）](#一mcp-服务设计最佳实践best-practices)
  - [1.1 速查表](#11-速查表)
  - [1.2 服务命名规范](#12-服务命名规范)
  - [1.3 工具命名与设计](#13-工具命名与设计)
  - [1.4 响应格式双模设计](#14-响应格式双模设计)
  - [1.5 分页与大输出控制](#15-分页与大输出控制)
  - [1.6 传输协议选型](#16-传输协议选型)
  - [1.7 安全最佳实践](#17-安全最佳实践)
  - [1.8 工具注解规范（Tool Annotations）](#18-工具注解规范tool-annotations)
  - [1.9 错误处理规范](#19-错误处理规范)
  - [1.10 测试与文档要求](#110-测试与文档要求)
- [二、MCP 服务黑盒评估编制指南（Evaluation Guide）](#二mcp-服务黑盒评估编制指南evaluation-guide)
  - [2.1 概述、速查表与评估目的](#21-概述速查表与评估目的)
  - [2.2 考题编制 13 条军规（Question Guidelines）](#22-考题编制-13-条军规question-guidelines)
  - [2.3 答案设计 6 条准则（Answer Guidelines）](#23-答案设计-6-条准则answer-guidelines)
  - [2.4 五步零源码评估编制流程](#24-五步零源码评估编制流程)
  - [2.5 XML 考卷输出格式](#25-xml-考卷输出格式)
  - [2.6 正反考题深度范例](#26-正反考题深度范例)
  - [2.7 自解验证流程与 7 条高质量技巧](#27-自解验证流程与-7-条高质量技巧)
- [三、运行 MCP 黑盒评估全流程（Running Evaluations）](#三运行-mcp-黑盒评估全流程running-evaluations)
  - [3.1 环境准备与考卷格式](#31-环境准备与考卷格式)
  - [3.2 三种传输模式运行命令（PowerShell 5.1）](#32-三种传输模式运行命令powershell-51)
  - [3.3 命令行参数完整说明](#33-命令行参数完整说明)
  - [3.4 评估报告结构与保存](#34-评估报告结构与保存)
  - [3.5 端到端完整实战工作流](#35-端到端完整实战工作流)
  - [3.6 常见故障排查（Troubleshooting）](#36-常见故障排查troubleshooting)

---

## 一、MCP 服务设计最佳实践（Best Practices）

### 1.1 速查表

- **服务命名（Server Naming）**：
  - **Python**：`{service}_mcp`（例如 `slack_mcp`）
  - **Node / TypeScript**：`{service}-mcp-server`（例如 `slack-mcp-server`）
- **工具命名（Tool Naming）**：
  - 使用 `snake_case` 并携带服务前缀：`{service}_{action}_{resource}`
  - 示例：`slack_send_message`、`github_create_issue`
  - *Mio 聚合层补充*：Mio 挂载外部 MCP 服务时，在聚合层还会强制加 `<server>__<tool>` 双下划线命名空间并校验保留前缀冲突，防止外部工具冒充内置核心工具。
- **响应格式（Response Formats）**：
  - 同时支持 **JSON** 与 **Markdown** 两种格式
  - JSON 用于程序化结构解析，Markdown 用于模型/人类高效阅读
- **分页（Pagination）**：
  - 始终尊重 `limit` 参数
  - 返回 `has_more`、`next_offset`（或 `next_cursor`）、`total_count`
  - 默认页大小设为 **20–50** 条
- **传输层（Transport）**：
  - **Streamable HTTP**：远程服务、多客户端并发场景首选
  - **stdio**：本地集成、命令行工具与桌面子进程场景首选
  - 避免再新建旧版 **SSE** 传输（已被 Streamable HTTP 取代）

### 1.2 服务命名规范

严格遵循标准化命名模式：

- **Python**：采用 `{service}_mcp`（全小写加下划线）
  - 示例：`slack_mcp`、`github_mcp`、`jira_mcp`
- **Node / TypeScript**：采用 `{service}-mcp-server`（全小写加连字符）
  - 示例：`slack-mcp-server`、`github-mcp-server`、`jira-mcp-server`

名称应当具备通用性与业务辨识度，能直接从任务描述中自然推断出对应的集成服务，并且**不包含版本号**。

### 1.3 工具命名与设计

#### 工具命名 4 项要求

1. **采用 `snake_case`**：如 `search_users`、`create_project`、`get_channel_info`。
2. **携带服务前缀**：必须假设你的 MCP 服务会与多个其他 MCP 服务同时挂载在同一个 Agent 会话里：
   - 用 `slack_send_message` 而非泛化的 `send_message`；
   - 用 `github_create_issue` 而非泛化的 `create_issue`。
3. **动词开头、面向动作**：以明确动词起始（`get`、`list`、`search`、`create`、`update`、`delete` 等）。
4. **具体无歧义**：避免容易与其他服务撞名的宽泛通用词。

#### 工具设计 4 项要求

- 工具描述（description）必须**窄范围、无歧义**地界定功能边界；
- 工具描述必须与实际后端行为**严丝合缝**，不得夸大或遗漏副作用；
- 为每个工具完整提供工具注解（`readOnlyHint`、`destructiveHint`、`idempotentHint`、`openWorldHint`）；
- 保持单个工具操作**聚焦且原子化**，避免把无关读写动作揉进同一个超级工具。

### 1.4 响应格式双模设计

所有返回数据的读取类工具都应支持多种输出格式：

#### JSON 格式（`response_format="json"`）
- 机器可读的结构化数据；
- 包含全部可用字段与元数据；
- 字段名与数据类型保持跨接口一致；
- 适用于需要精确程序化解析与下游处理的场景。

#### Markdown 格式（`response_format="markdown"`，通常作为默认格式）
- 面向模型与人类高信噪比阅读的格式化文本；
- 善用标题、列表与轻量排版增强可读性；
- 将原始时间戳转换为人类可读日期时间；
- 同时呈现可读名称并在括号中附带 ID（如 `Alice Chen (U12345)`）；
- 省略冗余底层元数据，显著节省模型上下文 Token。

### 1.5 分页与大输出控制

凡是列举资源集合的工具，必须执行以下 5 项硬规则：

- **始终严格尊重 `limit` 参数**；
- **实现完整分页**：采用 `offset` 或游标（cursor）分页；
- **返回分页元数据**：明确给出 `has_more`、`next_offset` / `next_cursor` 与 `total_count`；
- **绝不把全量结果一次性装入内存**：面对海量数据集时尤为关键；
- **设置合理的默认页大小**：通常默认 **20–50** 条。

> *Mio 运行时协同*：在 Mio 中，单次工具/MCP 输出超过阈值（`> 25K` 字符或 `agentLimits.spillThresholdChars`）时会自动触发落盘溢出（Spill）并返回头尾摘要与偏移读取指引；上游 MCP 服务做好分页与字段裁剪可以从源头避免冲爆上下文窗口。

标准分页响应示例：
```json
{
  "total": 150,
  "count": 20,
  "offset": 0,
  "items": [],
  "has_more": true,
  "next_offset": 20
}
```

### 1.6 传输协议选型

#### Streamable HTTP

- **最适用场景**：远程服务端、Web 服务、多客户端并发接入。
- **核心特征**：
  - 基于 HTTP 的双向通信能力；
  - 原生支持多客户端同时连接；
  - 可作为标准云端/内网 Web 服务部署；
  - 支持服务端向客户端主动推送通知。
- **何时选用**：同时服务多个客户端、云端部署或与 Web 应用集成时。

#### stdio

- **最适用场景**：本地集成、命令行工具与桌面宿主子进程。
- **核心特征**：
  - 基于标准输入/输出流（stdin / stdout）通信；
  - 配置极简，无需监听端口或网络配置；
  - 直接作为客户端子进程拉起与托管。
- **何时选用**：本地开发环境工具、桌面应用集成、单用户单会话场景。
- **关键红线**：`stdio` 服务端**严禁向 `stdout` 打印任何日志**（所有诊断日志必须输出到 `stderr`），否则会直接破坏 JSON-RPC 协议帧。

#### 传输方式对比表

| 评估维度 | stdio | Streamable HTTP |
|---|---|---|
| **部署形态** | 本地（Local） | 远程（Remote） |
| **并发客户端** | 单客户端（Single） | 多客户端（Multiple） |
| **架构复杂度** | 低（Low） | 中（Medium） |
| **实时推送能力** | 否（No） | 是（Yes） |

### 1.7 安全最佳实践

#### 认证与鉴权（Authentication & Authorization）

- **OAuth 2.1**：
  - 使用可信证书颁发机构签发的安全 OAuth 2.1 流程；
  - 在执行任何业务逻辑前必须先校验访问令牌（access token）；
  - 仅接受明确签发给当前 MCP 服务受众（audience）的令牌，拒绝混用其他服务令牌。
- **API Keys**：
  - 密钥一律通过环境变量注入，**严禁硬编码进源码**；
  - 在服务端启动阶段即完成密钥存在性与有效性校验；
  - 鉴权失败时返回清晰、可定位的错误提示（但绝不回显密钥本身）。

#### 输入校验（Input Validation）

- 严格清洗并规范化文件路径，彻底阻断目录穿越（`../`、软链逃逸等）；
- 校验所有 URL 与外部资源标识符（防止 SSRF 与协议注入）；
- 校验参数长度、数组条目上限与数值范围；
- 在涉及系统调用处严防命令注入（优先参数数组而非 Shell 字符串拼接）；
- 对全部入参执行强 Schema 校验（如 Python 使用 Pydantic、TypeScript 使用 Zod、Rust 使用强类型 `serde` + 显式边界校验）。

#### 安全错误处理与资源回收

- 绝不向客户端暴露堆栈、SQL 语句、内部主机路径等底层实现错误；
- 将与安全相关的异常事件完整记录在服务端审计日志中；
- 向客户端返回有助于纠正调用、但不泄密的错误描述；
- 发生异常后必须可靠清理文件句柄、子进程、临时文件与连接资源。

#### DNS 重绑定防护（DNS Rebinding Protection）

面向运行在本机的 Streamable HTTP MCP 服务端：
- 必须启用 DNS 重绑定防护；
- 对所有入站连接严格校验 HTTP `Origin` 请求头；
- 监听地址明确绑定到 `127.0.0.1` 而非 `0.0.0.0`。

#### 无状态隔离（Per-Request Stateless Instance）

处理无状态外部或代理 MCP HTTP 请求时，应为**每次请求新建无状态 MCP 实例（per-request stateless instance）**，绝不在跨请求/跨用户间复用含会话态或凭证上下文的共享实例，防止凭证与状态串线。

### 1.8 工具注解规范（Tool Annotations）

完整声明以下四类注解，帮助宿主与模型理解工具语义：

| 注解名 | 类型 | 默认值 | 含义说明 |
|---|---|---|---|
| `readOnlyHint` | boolean | `false` | 工具不会对其运行环境产生任何写修改 |
| `destructiveHint` | boolean | `true` | 工具可能执行破坏性更新或不可逆删除 |
| `idempotentHint` | boolean | `false` | 相同参数重复调用不会产生额外副作用 |
| `openWorldHint` | boolean | `true` | 工具会与外部开放世界实体交互 |

> **安全铁律**：Annotations 只是语义提示（hints），**绝非安全保证**。客户端与运行时绝不能仅凭外部 MCP 服务自报的 `readOnlyHint: true` 就绕过权限审批或放行安全关键决策（在 Mio 中，一切权限裁决仍由 Rust 单源策略与显式审批兜底）。

### 1.9 错误处理规范

- 协议层错误使用标准 JSON-RPC 错误码；
- **业务/工具级错误必须在工具返回结果对象内部上报（`isError: true`）**，而非直接抛出协议级异常中断通道；
- 错误文本应具体且可行动，直接提示模型可尝试的下一步修正策略（例如缩小过滤条件、换用合法参数）；
- 不泄露内部实现细节；
- 出错路径同样要妥善释放资源。

标准错误处理代码示例（TypeScript）：
```typescript
try {
  const result = performOperation();
  return { content: [{ type: "text", text: result }] };
} catch (error) {
  return {
    isError: true,
    content: [{
      type: "text",
      text: `Error: ${error.message}. Try using filter='active_only' to reduce results.`
    }]
  };
}
```

### 1.10 测试与文档要求

#### 全面测试覆盖 5 大维度

- **功能测试（Functional）**：验证合法与非法入参下的正确行为；
- **集成测试（Integration）**：验证与真实外部系统或协议边界的交互；
- **安全测试（Security）**：验证鉴权拒止、输入清洗、路径/注入拦截与限流策略；
- **性能测试（Performance）**：验证并发负载、大数据集分页与超时兜底表现；
- **错误处理测试（Error Handling）**：验证错误上报格式（`isError: true`）及异常后的资源清理。

#### 文档交付 5 项硬要求

- 清晰完整地说明所有暴露工具与服务端能力；
- 每个核心特性至少提供 **3 个可运行的真实示例**；
- 明确记录安全注意事项与攻击面边界；
- 精确写明所需的权限范围与访问级别；
- 说明限流阈值与性能特征。

---

## 二、MCP 服务黑盒评估编制指南（Evaluation Guide）

### 2.1 概述、速查表与评估目的

#### 评估的真正目的

衡量一个 MCP 服务质量高低的标准，**不是**它的代码实现了多少接口或多么全面，而是**它的工具设计（入参/出参 Schema、docstring/工具描述与实际功能）能否让一个没有任何额外先验上下文、只能调用该 MCP 服务工具的 LLM，准确回答真实且高难度的复杂问题**。

#### 核心速查表

- 编写 **10 道人类可读考题**；
- 所有考题必须满足：**只读（READ-ONLY）**、**相互独立（INDEPENDENT）**、**非破坏（NON-DESTRUCTIVE）**、**幂等（IDEMPOTENT）**；
- 每道题都真实、清晰、简洁、无歧义且**高度复杂**（可能需要模型连续调用多个甚至**数十次**工具调用与多步推理）；
- 每道题的答案必须是**预先核实的单一可验证值**；
- 答案必须**长期稳定（STABLE / STATIONARY）**，不会随时间推移而改变。

#### 标准输出 XML 结构预览

```xml
<evaluation>
   <qa_pair>
      <question>Your question here</question>
      <answer>Single verifiable answer</answer>
   </qa_pair>
</evaluation>
```

### 2.2 考题编制 13 条军规（Question Guidelines）

#### A. 核心基础要求（第 1–3 条）

1. **考题必须绝对独立**
   - 任何一道题都不能依赖其他题目的答案；
   - 不能假设在解答前序题目时产生过任何写入状态。
2. **考题必须仅需非破坏且幂等的工具调用**
   - 绝不能要求或诱导模型通过修改远端/本地状态来推导出正确答案。
3. **考题必须真实、清晰、简洁且足够复杂**
   - 必须迫使被测 LLM 调用多个（甚至数十个）工具或连续多步推理才能求解。

#### B. 复杂度与推理深度（第 4–7 条）

4. **考题必须要求深度多跳探索（Multi-hop）**
   - 设计需要拆解为多个子问题、串联多次顺序工具调用的多跳考题；
   - 每一步查询都依赖并受益于上一步检索到的中间线索。
5. **考题可以且应当要求广泛分页与深挖历史数据**
   - 可能需要跨越多页列表持续翻页；
   - 可能需要查询 1–2 年前的历史冷数据才能找到冷门精确信息；
   - 题目整体必须**有真实难度（DIFFICULT）**。
6. **考题必须考察深层理解而非浅表匹配**
   - 避免表层一查即得的问题；
   - 可以将复杂判断设计成需要检索证据佐证的 **True/False（真/假）题**；
   - 也可以使用**单选题（Multiple-Choice）**形式，迫使 LLM 逐一检索并证伪不同假设。
7. **考题绝不能仅靠直白关键词搜索秒解**
   - 题干中**不要直接照抄目标文本里的精确关键词**；
   - 改用同义词、关联概念或语义转述来指代目标对象；
   - 迫使模型执行多轮搜索、分析多个相关条目、抽取上下文并综合推导最终答案。

#### C. 工具能力压测（第 8–11 条）

8. **考题应对工具返回值施加真实压力测试**
   - 主动触发会返回大型 JSON 对象或长列表的接口，检验大载荷下工具输出与模型上下文的抗压能力；
   - 覆盖多模态与多类型数据字段的理解：
     - ID 与人类名称；
     - 时间戳与日期时间（年、月、日、秒）；
     - 文件 ID、文件名、扩展名与 MIME 类型；
     - URL、全局标识符（GID）等；
   - 探测工具是否能完整返回各类关键业务形态的数据。
9. **考题应绝大多数贴合真实人类使用诉求**
   - 聚焦人类借助 LLM 真正关心的信息检索与综合研判任务，而非生造毫无业务意义的文字游戏。
10. **考题可设计为需要数十次工具调用**
    - 考验有限上下文窗口下的多步检索策略；
    - 倒逼 MCP 服务端优化返回体结构、精简噪声信息。
11. **纳入具备策略歧义的考题**
    - 允许题干存在一定的路径歧义，或要求模型在多个相近工具间做出艰难抉择；
    - 故意检验模型在可能选错工具或误判假设时的自我纠偏能力；
    - **铁律**：尽管求解路径可以有歧义，但**最终仍必须存在唯一、明确、可验证的标准答案**。

#### D. 长期稳定性与不自我设限（第 12–13 条）

12. **考题设计必须保证答案永不随时间变化**
    - 严禁依赖会动态演变的“当前实时状态”；
    - 反面禁例——绝不要去统计：
      - 某条帖子的当前表情回应（reaction）数；
      - 某个讨论串当前的回复总数；
      - 某个频道当前的在线/总成员数。
13. **绝不要让当前 MCP 服务的能力局限反过来阉割考题设计**
    - 大胆设计具有真实挑战性的复杂考题；
    - 允许部分考题暴露出当前 MCP 工具集尚难直接求解的短板；
    - 允许要求特定输出格式（如日期时间字符串 vs Epoch 时间戳、JSON vs Markdown）；
    - 允许题目需要数十次调用才能完成——评估的目标正是暴露 MCP 设计缺陷并驱动迭代。

### 2.3 答案设计 6 条准则（Answer Guidelines）

1. **必须可通过直接字符串精确比对（Direct String Comparison）验证**
   - 若答案存在多种合理书写格式，必须在**题干中显式锁定输出格式**（例如：“请使用 `YYYY/MM/DD` 格式”、“仅回答 `True` 或 `False`”、“仅回答 `A`、`B`、`C` 或 `D`，不要附带任何其他文字”）；
   - 答案须为单一可验证值，合法形态包括：
     - 用户 ID、用户名、显示名、名（first name）、姓（last name）；
     - 频道 ID、频道名；
     - 消息 ID、精确消息字符串；
     - URL、标题；
     - 精确数值；
     - 时间戳、日期时间；
     - 布尔值（用于 True/False 题）；
     - 邮箱地址、电话号码；
     - 文件 ID、文件名、文件扩展名；
     - 单选题选项字母；
   - 不应要求复杂特殊排版或嵌套结构，以便评测器用直接字符串比对稳定判分。

2. **绝大多数答案应优先采用人类可读格式**
   - 优先选用姓名、日期时间、文件名、标题、URL、`yes/no`、`true/false`、`A/B/C/D` 等人类直观可读值，而非晦涩的内部不透明 ID（仅少量场景可接受 ID）。

3. **答案必须静态平稳（STABLE / STATIONARY）**
   - 优先锚定历史归档内容（例如已结束的对话、已上线的项目、已关闭的历史问题）；
   - 基于“已封闭（closed）”的事实概念出题，确保未来任意时刻重跑答案恒定不变；
   - 可通过显式锁定固定时间窗口来隔绝后续新增数据的干扰；
   - 指代必须足够具体（例如检索某篇文档或论文标题时，须精确限定条件，防止被日后新发表内容混淆）。

4. **答案必须清晰无歧义**
   - 题干设计确保只有唯一正解，且该正解确实可以通过调用 MCP 服务工具推导得出。

5. **答案类型与数据维度保持多样性**
   - 10 道题的答案应覆盖不同实体概念与格式维度：
     - 用户维度：用户 ID、用户名、显示名、名、姓、邮箱、电话；
     - 频道/空间维度：频道 ID、频道名、频道主题；
     - 消息/事件维度：消息 ID、消息文本、时间戳、具体月份/日期/年份。

6. **严禁使用复杂复合结构作为答案**
   - 禁止输出无序多值列表、复杂嵌套对象、一串 ID 或长段自由自然语言——**除非**该字符串具有绝对唯一、不可能被模型写成其他顺序或格式的规范形式，且可由直接字符串比对稳定复现。

### 2.4 五步零源码评估编制流程

#### Step 1：文档检视（Documentation Inspection）
- 通读目标上游 API 的官方文档，掌握全部可用端点、过滤参数与业务能力；
- 存在模糊点时，通过公开资料进一步查证；
- **尽可能高度并行化**本步骤；
- 确保参与本步的每个子代理**仅查阅文档文件或网页说明**。

#### Step 2：工具检视（Tool Inspection）
- 直接列举目标 MCP 服务暴露的全部工具清单；
- 仔细研读每个工具的入参/出参 Schema、docstring 与工具描述；
- **本阶段暂不实际调用工具**。

#### Step 3：建立深度认知（Developing Understanding）
- 反复迭代 Step 1 与 Step 2，直到对目标业务域与 MCP 工具边界形成清晰直觉；
- 构思真实、高难度且能全面考验工具短板的题型方向；
- **绝对红线：在编制评估的任何阶段，都严禁阅读 MCP 服务端自身的实现源码！** 完全依靠外部文档、工具描述与真实数据探查，以真正站在“零源码黑盒 LLM”视角出题。

#### Step 4：只读内容探查（Read-Only Content Inspection）
- 在充分理解 API 与工具后，**实际调用 MCP 工具**探查目标环境中的真实数据（用户、频道、消息、项目、任务、历史记录等），为编题寻找可靠锚点；
- **只允许执行只读、非破坏、幂等操作**，严禁调用任何写操作工具；
- 同样**严禁阅读 MCP 服务端实现源码**；
- 使用多个独立子代理并行开展不同维度的只读探索，但每个子代理都必须恪守只读/非破坏/幂等纪律；
- **防爆上下文关键护栏**：部分工具可能一次性返回极大量数据导致上下文瞬间溢出。探查时必须坚持**小步、增量、定向**调用：
  - 所有列表查询一律显式传入较小的 `limit` 参数（`< 10`）；
  - 善用分页游标按需下钻。

#### Step 5：生成 10 道正式考题（Task Generation）
- 基于 Step 4 确认的真实历史静态内容，严格对照 2.2 节 13 条出题军规与 2.3 节 6 条答案准则，撰写 10 道人类可读考题并配对精确标准答案。

### 2.5 XML 考卷输出格式

每个问答对由 `<qa_pair>` 包裹 `<question>` 与 `<answer>` 组成，完整考卷采用如下 XML 结构：

```xml
<evaluation>
   <qa_pair>
      <question>Find the project created in Q2 2024 with the highest number of completed tasks. What is the project name?</question>
      <answer>Website Redesign</answer>
   </qa_pair>
   <qa_pair>
      <question>Search for issues labeled as "bug" that were closed in March 2024. Which user closed the most issues? Provide their username.</question>
      <answer>sarah_dev</answer>
   </qa_pair>
   <qa_pair>
      <question>Look for pull requests that modified files in the /api directory and were merged between January 1 and January 31, 2024. How many different contributors worked on these PRs?</question>
      <answer>7</answer>
   </qa_pair>
   <qa_pair>
      <question>Find the repository with the most stars that was created before 2023. What is the repository name?</question>
      <answer>data-pipeline</answer>
   </qa_pair>
</evaluation>
```

### 2.6 正反考题深度范例

#### 优秀考题范例（Good Questions）

**范例 1：需要深度多跳探索（GitHub MCP）**
```xml
<qa_pair>
   <question>Find the repository that was archived in Q3 2023 and had previously been the most forked project in the organization. What was the primary programming language used in that repository?</question>
   <answer>Python</answer>
</qa_pair>
```
- **亮点剖析**：需要多轮查询筛出 2023 Q3 归档的仓库；对比历史 fork 数锁定最高项目；再下钻仓库详情提取主语言；答案为单一可比对文本；基于已归档历史数据，永不漂移。

**范例 2：无直白关键词的语义理解与跨文档追踪（项目管理 MCP）**
```xml
<qa_pair>
   <question>Locate the initiative focused on improving customer onboarding that was completed in late 2023. The project lead created a retrospective document after completion. What was the lead's role title at that time?</question>
   <answer>Product Manager</answer>
</qa_pair>
```
- **亮点剖析**：不直接给出精确项目名，而是用语义转述（“聚焦改善客户引导体验的专项”）；要求结合时间窗定位已完结项目，再找到负责人及其撰写的复盘文档提取当时职级；人类可读且基于已完结工作长期稳定。

**范例 3：跨页聚合与时间窗口计算（缺陷跟踪 MCP）**
```xml
<qa_pair>
   <question>Among all bugs reported in January 2024 that were marked as critical priority, which assignee resolved the highest percentage of their assigned bugs within 48 hours? Provide the assignee's username.</question>
   <answer>alex_eng</answer>
</qa_pair>
```
- **亮点剖析**：要求组合过滤日期、优先级与状态；按处理人分组计算 48 小时内关闭率；考验时间戳差值计算与多页翻页能力；输出为单一用户名，锚定历史封闭月份。

**范例 4：跨实体与多数据类型综合研判（CRM MCP）**
```xml
<qa_pair>
   <question>Find the account that upgraded from the Starter to Enterprise plan in Q4 2023 and had the highest annual contract value. What industry does this account operate in?</question>
   <answer>Healthcare</answer>
</qa_pair>
```
- **亮点剖析**：需要识别套餐变更事件流并定位 Q4 2023 由 Starter 升至 Enterprise 的客户；横向比较年度合同额；再关联客户档案查出所属行业；答案简洁明确且基于已成交历史记录。

#### 劣质考题反例（Poor Questions）

**反例 1：答案随时间动态漂移**
```xml
<qa_pair>
   <question>How many open issues are currently assigned to the engineering team?</question>
   <answer>47</answer>
</qa_pair>
```
- **缺陷剖析**：随着工单新建、关闭或转派，答案随时变化，依赖动态“当前状态”，无法作为稳定回归基准。

**反例 2：直白关键词一搜即中、毫无深度**
```xml
<qa_pair>
   <question>Find the pull request with title "Add authentication feature" and tell me who created it.</question>
   <answer>developer123</answer>
</qa_pair>
```
- **缺陷剖析**：直接照抄 PR 精确标题，单次关键词搜索即可秒解，完全未测试多跳探索、上下文理解或数据综合能力。

**反例 3：答案格式与顺序充满歧义**
```xml
<qa_pair>
   <question>List all the repositories that have Python as their primary language.</question>
   <answer>repo1, repo2, repo3, data-pipeline, ml-tools</answer>
</qa_pair>
```
- **缺陷剖析**：返回列表的排序方式与分隔格式不唯一（JSON 数组、逗号、换行、字母序或时间序），直接字符串比对必然误判；应当改问聚合计数或最高值单实体（如星标最多的仓库名）。

### 2.7 自解验证流程与 7 条高质量技巧

#### 编制完成后的 5 步自解验证（Verification Process）

1. **检查 XML 结构合法性**，确认标签与 Schema 完整无误；
2. **亲自逐题并行解题**：将每道考题作为独立任务，仅通过 MCP 工具亲自求解验证标准答案（建议并行分派子任务避免单上下文爆满）；
3. **审查写操作风险**：标记任何解题过程中意外需要写操作或破坏性操作的题目；
4. **汇总并修正全部正确答案**：用实测核验的唯一准确答案替换任何偏差项；
5. **剔除违规考题**：直接删除任何需要写操作或破坏性操作才能求解的 `<qa_pair>` 并补足合规新题。

#### 高质量评估编制的 7 条实战技巧

1. **出题前先深度构思与全局规划**，不要边拍脑袋边凑数；
2. **凡可并行处皆并行**（文档阅读、只读探查、自解校验），兼顾效率与上下文预算；
3. **紧扣真实人类业务场景**，测出用户真正会踩的坑；
4. **设计真正有挑战性的难题**，探测 MCP 工具表达力与分页设计的极限；
5. **用历史归档与封闭时间窗锁死稳定性**，让考卷半年后重跑依旧有效；
6. **每题必经工具实解验真**，绝不凭印象写答案；
7. **根据试跑反馈持续迭代打磨**考题与 MCP 工具自身设计。

---

## 三、运行 MCP 黑盒评估全流程（Running Evaluations）

> 以下以标准 Python MCP 黑盒评估脚本（`evaluation.py`，依赖 `anthropic` 与 `mcp` 包）为例，完整说明跨传输模式运行、参数配置、报告解读与故障排查；全部命令已适配 Windows PowerShell 5.1 语法。

### 3.1 环境准备与考卷格式

1. **安装运行依赖**：
   ```powershell
   pip install -r scripts/requirements.txt
   # 或手工安装核心依赖：
   pip install anthropic mcp
   ```
2. **配置模型 API 密钥（PowerShell 5.1 环境变量语法）**：
   ```powershell
   $env:ANTHROPIC_API_KEY = "your_api_key_here"
   ```
3. **准备 XML 考卷文件（如 `evaluation.xml`）**：
   ```xml
   <evaluation>
      <qa_pair>
         <question>Find the project created in Q2 2024 with the highest number of completed tasks. What is the project name?</question>
         <answer>Website Redesign</answer>
      </qa_pair>
      <qa_pair>
         <question>Search for issues labeled as "bug" that were closed in March 2024. Which user closed the most issues? Provide their username.</question>
         <answer>sarah_dev</answer>
      </qa_pair>
   </evaluation>
   ```

### 3.2 三种传输模式运行命令（PowerShell 5.1）

> **关键前置差异**：
> - **`stdio` 传输**：评估脚本会自动拉起并托管 MCP 服务子进程，**不要**提前手工启动服务。
> - **`sse` / `http` 传输**：**必须先在独立进程中启动 MCP 服务**，评估脚本再连接到指定 URL。

#### 1. 本地 STDIO 服务端

基础运行：
```powershell
python scripts/evaluation.py `
  -t stdio `
  -c python `
  -a my_mcp_server.py `
  evaluation.xml
```

附带子进程环境变量运行：
```powershell
python scripts/evaluation.py `
  -t stdio `
  -c python `
  -a my_mcp_server.py `
  -e API_KEY=abc123 `
  -e DEBUG=true `
  evaluation.xml
```

#### 2. Server-Sent Events（SSE）服务端（须先启动服务）

```powershell
python scripts/evaluation.py `
  -t sse `
  -u https://example.com/mcp `
  -H "Authorization: Bearer token123" `
  -H "X-Custom-Header: value" `
  evaluation.xml
```

#### 3. Streamable HTTP 服务端（须先启动服务）

```powershell
python scripts/evaluation.py `
  -t http `
  -u https://example.com/mcp `
  -H "Authorization: Bearer token123" `
  evaluation.xml
```

### 3.3 命令行参数完整说明

```text
usage: evaluation.py [-h] [-t {stdio,sse,http}] [-m MODEL] [-c COMMAND]
                     [-a ARGS [ARGS ...]] [-e ENV [ENV ...]] [-u URL]
                     [-H HEADERS [HEADERS ...]] [-o OUTPUT]
                     eval_file
```

| 参数 | 归属类别 | 说明 |
|---|---|---|
| `eval_file` | 位置参数 | 评估 XML 考卷文件路径 |
| `-h`, `--help` | 通用选项 | 显示帮助信息 |
| `-t`, `--transport` | 通用选项 | 传输类型：`stdio`、`sse` 或 `http`（默认 `stdio`） |
| `-m`, `--model` | 通用选项 | 评测使用的模型 ID（如 `claude-3-7-sonnet-20250219`） |
| `-o`, `--output` | 通用选项 | 评估报告输出文件路径（省略时输出到标准输出） |
| `-c`, `--command` | stdio 专属 | 启动 MCP 服务的可执行命令（如 `python`、`node`） |
| `-a`, `--args` | stdio 专属 | 传给启动命令的参数列表（如 `server.py`） |
| `-e`, `--env` | stdio 专属 | 传给子进程的环境变量，格式为 `KEY=VALUE` |
| `-u`, `--url` | sse / http 专属 | MCP 服务端接入 URL |
| `-H`, `--header` | sse / http 专属 | HTTP 请求头，格式为 `Key: Value` |

### 3.4 评估报告结构与保存

评估脚本会生成结构化 Markdown 报告，包含两大板块：

- **汇总统计（Summary Statistics）**：
  - 总体准确率（正确数 / 总题数）；
  - 单题平均耗时；
  - 单题平均工具调用次数；
  - 全部考题总工具调用次数。
- **逐题详情（Per-Task Results）**：
  - 题干与预期标准答案；
  - 被测 Agent 实际作答；
  - 判分结果（通过 ✅ / 失败 ❌）；
  - 耗时与完整工具调用明细；
  - Agent 对自身解题路径的复盘总结；
  - **Agent 对 MCP 工具可用性的直接反馈意见**（用于反向驱动 Schema 与描述改进）。

保存报告到文件：
```powershell
python scripts/evaluation.py `
  -t stdio `
  -c python `
  -a my_server.py `
  -o evaluation_report.md `
  evaluation.xml
```

### 3.5 端到端完整实战工作流

1. **创建考卷文件（`my_evaluation.xml`）**：
   ```xml
   <evaluation>
      <qa_pair>
         <question>Find the user who created the most issues in January 2024. What is their username?</question>
         <answer>alice_developer</answer>
      </qa_pair>
      <qa_pair>
         <question>Among all pull requests merged in Q1 2024, which repository had the highest number? Provide the repository name.</question>
         <answer>backend-api</answer>
      </qa_pair>
      <qa_pair>
         <question>Find the project that was completed in December 2023 and had the longest duration from start to finish. How many days did it take?</question>
         <answer>127</answer>
      </qa_pair>
   </evaluation>
   ```
2. **安装依赖并配置环境变量**：
   ```powershell
   pip install -r scripts/requirements.txt
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   $env:ANTHROPIC_API_KEY = "your_api_key"
   ```
3. **运行黑盒评估并落盘报告**：
   ```powershell
   python scripts/evaluation.py `
     -t stdio `
     -c python `
     -a github_mcp_server.py `
     -e GITHUB_TOKEN=ghp_xxx `
     -o github_eval_report.md `
     my_evaluation.xml
   ```
4. **审阅报告并闭环迭代**：打开 `github_eval_report.md`，核查各题通过/失败原因，重点阅读 Agent 对工具描述、字段缺失和分页体验的反馈，据此迭代 MCP 服务设计并重跑验证。

### 3.6 常见故障排查（Troubleshooting）

#### 连接错误（Connection Errors）
- **STDIO**：检查 `-c` 命令与 `-a` 参数路径是否正确、子进程是否意外向 `stdout` 打印了非协议日志；
- **SSE / Streamable HTTP**：检查服务是否已启动、URL 是否可达、鉴权与自定义 Header 是否正确；
- 核对必需的 API 密钥是否已通过环境变量或请求头正确注入。

#### 准确率偏低（Low Accuracy）
- 逐题阅读报告中 Agent 对工具的具体反馈；
- 核查工具描述是否足够清晰、无歧义且准确反映过滤/排序能力；
- 核查入参 Schema 与默认值说明是否完备；
- 评估工具返回体是否过胖（淹没关键信息）或过瘦（缺失关键关联 ID/时间戳）；
- 检查错误提示是否给出可执行的下一步修正建议。

#### 超时问题（Timeout Issues）
- 切换推理与工具规划能力更强的模型；
- 排查工具是否一次返回过多未裁剪数据导致上下文膨胀与推理变慢；
- 验证分页游标与 `limit` 是否真正生效（避免死循环重复拉同一页）；
- 核查个别考题是否因外部接口限流或步数过于极端需要适度校准。
