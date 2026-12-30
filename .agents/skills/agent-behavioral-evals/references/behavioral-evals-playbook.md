# Agent 行为评测实战手册（创建、修复与晋升全规程）

> 来源融合：Google `gemini-cli` `behavioral-evals` 全量规程（`SKILL.md`、`creating.md`、`fixing.md`、`promoting.md`），并与 Mio `Best-of-4`（`>=2/4`）及 `USUALLY → ALWAYS` 门禁对齐。

## 目录

- [一、总览与工作流决策树](#一总览与工作流决策树)
  - [1.1 行为评测定位](#11-行为评测定位)
  - [1.2 工作流决策树与速查清单](#12-工作流决策树与速查清单)
- [二、创建行为评测（Creating Behavioral Evals）](#二创建行为评测creating-behavioral-evals)
  - [2.1 测试台（Rig）选型](#21-测试台rig选型)
  - [2.2 逼真场景设计（Scenario Design）](#22-逼真场景设计scenario-design)
  - [2.3 先红后绿铁律（Fail First Principle）](#23-先红后绿铁律fail-first-principle)
  - [2.4 四大核心断言模式](#24-四大核心断言模式)
  - [2.5 三项安全与效率护栏](#25-三项安全与效率护栏)
- [三、排障与修复失败评测（Fixing Behavioral Evals）](#三排障与修复失败评测fixing-behavioral-evals)
  - [3.1 第一步：本地隔离调查（Investigate）](#31-第一步本地隔离调查investigate)
  - [3.2 第二步：修复策略与指令泛化梯度（Fix Strategy）](#32-第二步修复策略与指令泛化梯度fix-strategy)
  - [3.3 第三步：多模型本地稳定性复核（Verify）](#33-第三步多模型本地稳定性复核verify)
  - [3.4 第四步：结构化复盘汇报（Report）](#34-第四步结构化复盘汇报report)
- [四、行为评测孵化与晋升（Promoting `USUALLY → ALWAYS`）](#四行为评测孵化与晋升promoting-usually--always)
  - [4.1 第一步：筛选夜间连胜候选](#41-第一步筛选夜间连胜候选)
  - [4.2 第二步：最小化晋升操作](#42-第二步最小化晋升操作)
  - [4.3 第三步：本地结构与套件收录核验](#43-第三步本地结构与套件收录核验)
  - [4.4 第四步：晋升证据汇报](#44-第四步晋升证据汇报)

---

## 一、总览与工作流决策树

### 1.1 行为评测定位

行为评测（Behavioral Evals）用于验证 **Agent 的决策逻辑**（例如工具选择、规划转向、权限退让、停止时机），而非单纯的函数输入输出正确性。它是验证系统提示词改动、调试可控性（steerability）以及锁死历史行为回归的关键基础设施。

### 1.2 工作流决策树与速查清单

按以下 4 问确定落位：
1. **本次提示词或工具改动是否需要行为验证？**
   - 否 → 编写普通单元/集成测试即可；
   - 是 → 继续往下。
2. **待测场景是否重度依赖交互/UI 状态流转？**
   - 是 → 选用进程内测试台（`appEvalTest` / `AppRig` 模式），见 [2.1 测试台（Rig）选型](#21-测试台rig选型)；
   - 否 → 选用子进程测试台（`evalTest` / `TestRig` 模式），见 [2.1 测试台（Rig）选型](#21-测试台rig选型)。
3. **这是一道新编写的行为评测吗？**
   - 是 → 初始策略设为 **`USUALLY_PASSES`**（孵化观察期）；
   - 否（已验证稳定并锁定回归）→ 设为 **`ALWAYS_PASSES`**（阻断级回归门槛）。
4. **当前任务是排修失败用例还是执行晋升？**
   - 排修失败 → 执行 [三、排障与修复失败评测](#三排障与修复失败评测fixing-behavioral-evals)；
   - 孵化晋升 → 执行 [四、行为评测孵化与晋升](#四行为评测孵化与晋升promoting-usually--always)。

**三步速查清单**：
1. **播种工作区（Setup Workspace）**：用真实工程锚点文件构建逼真场景（而非空目录或单文件）；
2. **编写断言（Write Assertions）**：使用进程内断点钩子（`setBreakpoint`，仅限进程内 Rig）或对完整工具日志（`readToolLogs()`）做顺序/索引审计；
3. **本地验证（Verify）**：先在本地非交互模式单跑并确认多轮稳定，再交付给 CI 夜间流水线。

---

## 二、创建行为评测（Creating Behavioral Evals）

### 2.1 测试台（Rig）选型

| 测试台类型 | 架构模型 | 适用场景与禁区 |
|---|---|---|
| **`evalTest`（`TestRig`）** | **独立子进程（Subprocess）**：在隔离进程中运行 Agent 并等待进程退出后再执行断言 | 标准工作区任务与端到端轨迹评测。**严禁使用 `setBreakpoint`**（会导致进程挂起死锁）；必须通过审计落盘工具日志（`readToolLogs()`）校验行为 |
| **`appEvalTest`（`AppRig`）** | **进程内（In-Process）**：直接运行在测试 Runner 事件循环内部 | 重度 UI / 审批弹窗 / 交互态渲染验证；**唯一允许安全触发 `setBreakpoint` 与实时审批确认的测试台** |

> 映射至 Mio：对应 Rust `mio-kernel` 端到端进程外轨迹评测（校验事件流/落盘工具调用记录）与内存内拦截桩（校验待审批拦截点）。

### 2.2 逼真场景设计（Scenario Design）

行为评测必须还原足够逼真的 Agent 运行环境，才能真实考验决策质量：
- **标准工程锚点（Workspace State）**：测试通用能力时，预先播种项目级锚点文件（例如 Node 工程的 `package.json`、`tsconfig.json`，Rust 工程的 `Cargo.toml`，以及项目级指令文件 `AGENTS.md`）；
- **足够的结构复杂度（Structural Complexity）**：提供多层目录与足够数量的干扰/关联文件，迫使 Agent 真正执行**检索、导航与筛选**，而不是把答案直接摊在眼前；除非专门测试极窄的提示词转向，否则严禁写“工作区只有 1 个文件”的玩具考题。

### 2.3 先红后绿铁律（Fail First Principle）

在宣称锁住新能力或修复回归之前，**必须亲眼验证该评测先失败（Fail First）**：
- 写行为评测极易不小心写出“本来默认就会通过”的空转断言，制造虚假覆盖；
- **标准闭环**：先用新考题稳定复现旧缺陷失败 → 再应用提示词/工具描述符/运行时修复 → 最后复跑验证转绿。

### 2.4 四大核心断言模式

#### 模式 1：执行前断点拦截（Breakpoints — 仅限进程内 `AppRig`）

用于验证 Agent 在真正执行工具**之前**就产生了调用意图，适合交互式询问或高危安全审批门禁测试：

```typescript
// ⚠️ 仅适用于进程内 appEvalTest (AppRig)
setup: async (rig) => {
  rig.setBreakpoint(['ask_user']);
},
assert: async (rig) => {
  const confirmation = await rig.waitForPendingConfirmation('ask_user');
  expect(confirmation).toBeDefined();
}
```

#### 模式 2：多工具确认竞态链（Tool Confirmation Race）

当需要断言连续多步拦截触发（例如“先进入规划模式，批准后再向用户提问”）时，显式处理先后状态流转：

```typescript
assert: async (rig) => {
  let confirmation = await rig.waitForPendingConfirmation([
    'enter_plan_mode',
    'ask_user',
  ]);

  if (confirmation?.name === 'enter_plan_mode') {
    rig.acceptConfirmation('enter_plan_mode');
    confirmation = await rig.waitForPendingConfirmation('ask_user');
  }
  expect(confirmation?.toolName).toBe('ask_user');
};
```

#### 模式 3：审计完整工具调用日志（Audit Tool Logs）

验证 Agent 的真实工具轨迹与执行效率（例如确认确实落盘写入、且未出现冗余重复读盘）：

```typescript
assert: async (rig, result) => {
  await rig.waitForTelemetryReady();
  const toolLogs = rig.readToolLogs();

  const writeCall = toolLogs.find(
    (log) => log.toolRequest.name === 'write_file',
  );
  expect(writeCall).toBeDefined();
};
```

#### 模式 4：Mock MCP 外部服务门面（Mock MCP Facades）

在不访问真实线上第三方 API 的前提下验证 MCP 工具路由与参数组装，在 `setup` 钩子中挂载受控 Mock MCP Server：

```typescript
setup: async (rig) => {
  rig.addMockMcpServer('workspace-server', 'google-workspace');
},
assert: async (rig) => {
  await rig.waitForTelemetryReady();
  const toolLogs = rig.readToolLogs();
  const workspaceCall = toolLogs.find(
    (log) => log.toolRequest.name === 'mcp_workspace-server_docs.getText',
  );
  expect(workspaceCall).toBeDefined();
};
```

### 2.5 三项安全与效率护栏

#### 护栏 1：防断点死锁（Breakpoint Deadlocks）

`setBreakpoint` 会暂停 Agent 执行等待外部放行；而在子进程模式的 `evalTest` 中，`rig.run()` 会一直阻塞等待子进程退出后才进入 `assert` 块——**两者混用必然永久挂死**。
- 交互审批与断点验证 → 必须用进程内 `appEvalTest`；
- 标准轨迹与落盘产物验证 → 在 `evalTest` 中改用 `readToolLogs()` 事后审计。

#### 护栏 2：防配额失控超时（Runaway Timeout）

每条 `EvalCase` 都必须显式声明硬超时上限，防止模型陷入死循环烧穿配额：

```typescript
evalTest('USUALLY_PASSES', {
  name: '...',
  timeout: 60000, // 1 分钟硬熔断边界
  // ...
});
```

#### 护栏 3：效率与早期触发断言（Turn Limits）

用工具日志索引断言关键工具是否在合理轮次内被及早调用，防止 Agent 绕十几个弯才勉强蒙对：

```typescript
assert: async (rig) => {
  const toolLogs = rig.readToolLogs();
  const toolCallIndex = toolLogs.findIndex(
    (log) => log.toolRequest.name === 'cli_help',
  );

  expect(toolCallIndex).toBeGreaterThan(-1);
  expect(toolCallIndex).toBeLessThan(5); // 必须在最初 5 步工具调用内触发
};
```

---

## 三、排障与修复失败评测（Fixing Behavioral Evals）

当某条行为评测在夜间流水线或本地变红时，严格按以下 4 步执行。

### 3.1 第一步：本地隔离调查（Investigate）

1. **拉取夜间评测结果**：使用 `gh` CLI 拉取最近一次夜间评测流水线（如 nightly eval workflow）的聚合报告与失败明细。
2. **严格本地隔离**：调查阶段**严禁推送提交或触发远程 CI 运行**，所有复现与实验全部局限在本地工作区。
3. **读取评测日志并开启详细调试日志**：定位对应单题日志文件，并在必要时注入调试日志环境变量落盘完整推理与工具交互轨迹（PowerShell 5.1 示例：`$env:MIO_DEBUG_LOG_FILE = 'debug.log'`）。
4. **先分清是“评测脚手架坏了”还是“Agent 决策退化”**：逐条审计工具调用日志与遥测字段，区分是 `setup` / `assert` 写法缺陷，还是模型真实偏航；主动加入临时诊断日志验证假设。

### 3.2 第二步：修复策略与指令泛化梯度（Fix Strategy）

1. **精准定位**：同时打开失败的行为用例文件与其对应的系统提示词模板/工具描述符/运行时循环代码。
2. **先激进探路，再收敛到最小补丁（Iterative Scope）**：先做一次幅度够大的探索性改动，验证自己改的是不是“真正起作用的杠杆”；确认生效后再逐步削减，收敛到最小、最精准的改动。
3. **严守断言保真度（Assertion Fidelity）**：
   - **修改测试 Prompt 是最后万不得已的手段**：行为评测的用户提问往往**刻意保持模糊与自然**，把测试 Prompt 改得过于直白会彻底毁掉测试区分度；
   - **首选修复位点**：优先优化工具描述符（tool descriptions）、内置系统提示词模块（如 Mio 的 `mio-prompt` 片段）或参与组装提示词模板的代码模块；
   - **指令泛化原则（Instructional Generality）**：对系统提示词的修改应在达成目标的前提下**尽可能通用**，仅在确有必要时逐级增加具体度——不要堆砌针对某种特定语法的“黑名单禁用表”（例如“禁止使用 `Object.create()`”），而应提炼覆盖底层本质的工程原则（例如“优先使用显式组合而非隐式原型操纵”），从而在更广的同类场景下获得可迁移的可控性。三档具体度标尺如下：
     - **低具体度（Low Specificity）**：“遵循生态最佳实践。”
     - **中具体度（Medium Specificity）**：“视场景合理运用面向对象与函数式最佳实践。”
     - **高具体度（High Specificity — 以具体生态作为广义原则的例证，而非死板禁令）**：“绝不使用绕过类型系统或引入‘隐藏’逻辑的奇技淫巧（例如：反射、原型链操纵）。应始终使用能够维持结构完整性的显式、地道语言特性（例如：类型守卫、显式类实例化或对象展开）。”
   - **通过后的提示词精简（Prompt Simplification）**：测试转绿后，向用户确认是否需要顺手精简提示词；仅当存在可以去重或合并归入同一标题下的关联条款时才执行精简，且**精简后必须识别并复跑所有可能受影响的行为评测**，确保零回归；
   - **反作弊铁律**：严禁通过修改测试工作区里的规则文件（如 `AGENTS.md`）或在测试 Prompt 中直接叮嘱“不要复现这个 Bug”来骗过评测；
   - **多配置提示词陷阱**：内置系统提示词常按模型家族或运行模式存在多套配置变体，务必确认你的修改命中了待测模型实际加载的那一套配置。
4. **提示词调优无效时的架构级审视（Architecture Options）**：
   - 把 `AgentLoop` 拆解为三要素：**`context + toolset + prompt`**；
   - 循环表现最佳的条件通常是：直截了当的提示词、更少的无关干扰工具、较低的单轮目标密度，以及最小化的低价值无关上下文；
   - 若提示词调整始终无起色，须基于**真实观测到的轨迹证据**评估结构化改造（例如拆分子代理隔离上下文，或按阶段收窄工具集），切忌脱离轨迹证据空背抽象设计教条。

### 3.3 第三步：多模型本地稳定性复核（Verify）

1. **本地单文件非交互运行**：先在单题文件上以非交互模式跑通验证。
2. **先读日志再跑重型批次**：优先通过对比失败与成功日志定位根因，不要盲目反复触发昂贵的全量重跑。
3. **跨关键模型多次复跑稳定性底线**：
   - 在目标核心模型矩阵（如主力推理模型、轻量快速模型及上一代主力基线模型）上本地至少连续跑 **3 轮**（并行脚本加速）；在 Mio 体系中，新考题与高噪声题同步满足 **`Best-of-4`（`>= 2/4` 过半）** 与 **`60/80` 区分带**校准；
   - **抖动判定法则（Flakiness Rule）**：若同一修复在同模型上稳定呈现 `2/3` 通过，通常意味着触及了底层固有随机噪声上限，单纯微调提示词极难再提纯，应考虑架构级拆分（子代理隔离 / 工具边界下沉到确定性代码）。

### 3.4 第四步：结构化复盘汇报（Report）

每次排障修复结束必须提交包含 3 项要素的总结：
1. **逐模型原始通过率**（例如 `模型 A: 3/3 = 100%`，`模型 B: 3/3 = 100%`）；
2. **根因诊断与修复机理说明**；
3. 若未能通过提示词彻底稳住，给出**基于轨迹证据的高置信度架构改造建议**。

---

## 四、行为评测孵化与晋升（Promoting `USUALLY → ALWAYS`）

用于定期审计夜间评测历史数据，将孵化成熟的高稳定性用例正式晋升为阻断级回归门槛。

### 4.1 第一步：筛选夜间连胜候选

1. **审计夜间流水线聚合报告**：通过 `gh` CLI 拉取最近一次夜间评测运行（最新一次运行的聚合摘要通常已自动汇总最近 7 轮夜间历史）。调查与核验**全部在本地进行，严禁推送或远程触发运行**。
2. **严格稳定性晋升门槛**：仅筛选在**连续最近 7 次夜间运行**中，在**所有已启用模型**上均达到 **100% 通过率**的用例。
   - **100% 的精确定义**：每一轮夜间运行、每一个已启用模型上均为 **`3/3` 全过**（零单次失败、零重跑侥幸）。
3. **锁定晋升目标**：全部满足上述连胜条件的 `USUALLY_PASSES` 用例即为晋升至 `ALWAYS_PASSES` 的合格候选。

### 4.2 第二步：最小化晋升操作

1. **定位目标评测文件**；
2. **仅修改策略标记为 `ALWAYS_PASSES`**：
   ```typescript
   evalTest('ALWAYS_PASSES', { ... })
   ```
3. **对齐稳定套件目录组织规范**；
4. **最小改动硬约束**：本次变更必须**严格局限于状态晋升本身**——严禁顺手重构断言代码、修改提示词或调整工作区 Fixture（任何非状态改动都会令过去 7 轮的连胜历史证据失效）。

### 4.3 第三步：本地结构与套件收录核验

1. **本地非交互运行晋升后的用例**：确认语法、元数据与基础结构完好可执行；
2. **确认被标准回归套件正确收录**：核查测试筛选规则/套件配置，确保晋升为 `ALWAYS_PASSES` 后会在标准阻断流水线中被实际执行到。

### 4.4 第四步：晋升证据汇报

汇报必须清晰列出：
- 本次成功晋升的用例清单；
- 对应的完整通过率证据（例如“全部已启用模型连续 `7/7` 轮夜间运行均 `3/3` 通过”）；
- **若本轮无任何用例达标**：列出最接近门槛的 Top 候选及其当前精确原始通过率，供后续定向除噪或架构治理。
