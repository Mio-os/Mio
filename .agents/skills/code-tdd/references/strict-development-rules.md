# 严格开发与测试纪律完整规范（Google 工程实践 × Mio 三端适配）

> 本规范完整移植自 Google 严格开发准则（Strict Development Rules），覆盖反假绿测试铁律、条件等待、Mock 治理、React 19 状态/副作用/渲染边界、核心服务解耦、架构边界审计、TypeScript 严格类型、跨终端宿主兼容以及反过度工程（Anti-AI-Slop），并平滑映射至 Mio 三端架构（`core/` Rust 核心、`desktop/` Tauri 2 + React 19、`android/` Compose）。

## 目录

- [一、测试工程铁律（Testing Guidelines）](#一测试工程铁律testing-guidelines)
  - [1.1 异步与条件等待（严禁固定 Sleep）](#11-异步与条件等待严禁固定-sleep)
  - [1.2 React / UI 状态变更测试（`act` 与统一渲染辅助）](#12-react--ui-状态变更测试act-与统一渲染辅助)
  - [1.3 黄金快照测试（Snapshots）](#13-黄金快照测试snapshots)
  - [1.4 类型安全的参数化测试](#14-类型安全的参数化测试)
  - [1.5 Mock 与 Fake 严格治理](#15-mock-与-fake-严格治理)
  - [1.6 测试代码中的严格类型](#16-测试代码中的严格类型)
- [二、React 前端工程准则（Desktop / Web）](#二react-前端工程准则desktop--web)
  - [2.1 `setState` 回调严禁触发副作用](#21-setstate-回调严禁触发副作用)
  - [2.2 渲染性能、I/O 与布局委托](#22-渲染性能io-与布局委托)
  - [2.3 键盘事件统一收口](#23-键盘事件统一收口)
  - [2.4 日志卫生](#24-日志卫生)
  - [2.5 状态管理、依赖完整与设置单一来源](#25-状态管理依赖完整与设置单一来源)
  - [2.6 严格节制 `useEffect`](#26-严格节制-useeffect)
  - [2.7 Context 与 Props 边界](#27-context-与-props-边界)
  - [2.8 代码结构与逻辑下沉](#28-代码结构与逻辑下沉)
- [三、内核与服务层工程准则（Rust Core 对齐）](#三内核与服务层工程准则rust-core-对齐)
- [四、架构边界审计（Package & Module Boundaries）](#四架构边界审计package--module-boundaries)
- [五、通用设计与交互原则](#五通用设计与交互原则)
- [六、TypeScript 严格类型最佳实践](#六typescript-严格类型最佳实践)
- [七、跨终端与宿主环境兼容性](#七跨终端与宿主环境兼容性)
- [八、代码清理与反过度工程（Anti-AI-Slop）](#八代码清理与反过度工程anti-ai-slop)

---

## 一、测试工程铁律（Testing Guidelines）

以下准则严格适用于项目内全部新增与修改代码。

### 1.1 异步与条件等待（严禁固定 Sleep）

- **永远使用带谓词的条件等待**，彻底禁用固定时长等待（例如 `await delay(100)`、`setTimeout` 赌时序、`Thread.sleep`、`tokio::time::sleep` 等）：
  - **Desktop / React（`desktop/`）**：统一使用测试库/项目封装的 `waitFor`（避免混用不带 React 刷新包裹的原生轮询导致 Flaky 与 `act` 警告），每次等待都必须携带明确的状态谓词；
  - **Android（`android/`）**：UI 测试使用 `compose.waitUntil`，协程测试使用确定性调度器与 `StandardTestDispatcher`；
  - **Rust（`core/`）**：使用通道/事件通知或带超时上限的条件轮询，不靠拍脑袋 sleep 碰运气。
- 混用错误的 `waitFor` 或硬编码延迟是测试间歇性抖动（Flaky）和虚假 `act` 警告的首要元凶。

```typescript
// ❌ 反例：固定延迟赌时序，CI 高负载下必抖动，快机器上白耗时间
await new Promise((resolve) => setTimeout(resolve, 150));
expect(screen.getByText('已保存')).toBeInTheDocument();

// ✅ 正例：带明确谓词的条件等待，条件一满足立刻通过
await waitFor(() => {
  expect(screen.getByText('已保存')).toBeInTheDocument();
});
```

### 1.2 React / UI 状态变更测试（`act` 与统一渲染辅助）

- 测试中所有会触发 React 组件状态更新的操作块，都必须包在 `act(...)` 中（或通过内部已自动包裹 `act` 的高阶测试交互 API 触发）。
- 优先使用项目统一封装的带上下文渲染辅助（如 `renderWithProviders`），避免在各个单测里直接裸调底层 `render` 并到处手写重复的 Provider，从根源消灭伪 `act` 警告。
- 如果多个测试用例都在重复手动包一层特定 Provider，应评估是否直接扩展公共的 `renderWithProviders` 辅助函数，而不是复制粘贴样板代码。

### 1.3 黄金快照测试（Snapshots）

- 验证结构化渲染输出或契约形态时，优先使用快照断言（如 `toMatchSnapshot`、黄金文件对比）而非零散脆弱的裸文本拼接匹配。
- **修改快照的铁律**：每当快照发生变化时，必须逐行审查 diff 确认每一处变化都是**明确有意的行为变更**，绝不允许无脑 `-u` 批量更新快照，把真正的回归 Bug 掩盖成“新基线”。
- *Mio 三端对齐*：SQLite 列契约守护见 `docs/specs/sqlite_columns_golden.json`；Rust 复杂结构对比优先用 `pretty_assertions::assert_eq!` 让失败 diff 一目了然。

### 1.4 类型安全的参数化测试

- 当多组输入共享同一套验证逻辑时，使用参数化测试消除重复样板代码。
- 必须为参数化表格中的每一列声明**显式严格类型**，避免测试数据滑落成隐式 `any`。

```typescript
interface AccessCase {
  readonly label: string;
  readonly status: number | null;
  readonly ok: boolean;
  readonly trusted: boolean;
  readonly expectedBanner: string;
}

const cases: readonly AccessCase[] = [
  { label: '未授权返回 401', status: 401, ok: false, trusted: false, expectedBanner: '需要验证' },
  { label: '网络中断无状态码', status: null, ok: false, trusted: false, expectedBanner: '连接失败' },
];

it.each(cases)('$label', ({ status, ok, trusted, expectedBanner }) => {
  const view = projectConnectionState({ status, ok, trusted });
  expect(view.banner).toBe(expectedBanner);
});
```

### 1.5 Mock 与 Fake 严格治理

1. **关键底层依赖只在文件顶部隔离（且尽量不 Mock）**：如果万不得已必须 Mock 文件系统（`fs`）、操作系统（`os`）或子进程（`child_process`），只允许在测试文件最顶部集中声明；更理想的做法是完全避免 Mock 这些底层依赖。
2. **复用既有 Mock 与 Fake**：优先复用仓库中已经维护好的测试替身与夹具，不要每个文件各写一套彼此漂移的新假对象。
3. **尽量避免 Mock 文件系统**：用真实临时目录跑出的行为才可靠；如果搭建真实文件场景过于繁琐，应改写为真实集成测试而非堆砌脆弱的 `fs` Mock（Mio Rust 侧用真实临时目录，Android 侧用真实 `OkioStorage`）。
4. **每次测试后彻底复位 Mock**：在 `afterEach` 中无条件调用 `vi.restoreAllMocks()`（或对应框架的清理钩子），防止某个用例的 spy/mock 泄漏污染后续用例。
5. **时间逻辑必用假时钟**：凡涉及倒计时、去抖、节流、重试退避、过期判定等时间敏感逻辑，使用假时钟（如 `vi.useFakeTimers()` 配合精准步进）彻底消除墙钟抖动。

### 1.6 测试代码中的严格类型

- 测试代码同样是工程一等公民：**严禁使用 `any`**；遇到外部未知载荷时仅使用精确类型或 `unknown` 并配合显式类型收窄。

---

## 二、React 前端工程准则（Desktop / Web）

适用于 Mio Desktop / Web（`desktop/`，React 19 + Tauri 2）全部界面组件与 Hooks。

### 2.1 `setState` 回调严禁触发副作用

- **绝对禁止**在 `setState(prev => ...)` 的函数式更新回调体内执行任何副作用（如发请求、派发事件、写存储、触发其他 state 更新或导航）。此类写法在 React 严格模式双调用与并发渲染下极易引发难以追踪的重复执行与状态撕裂，历史上高频造成严重缺陷。
- 遇到跨字段联动更新或需要同时依据旧状态触发后续逻辑时，优先改用 **`useReducer`** 将纯状态迁移与副作用清晰分离，或在确有必要时借助 `useRef` 持有最新句柄并在事件处理器中触发副作用。

```typescript
// ❌ 反例：在 setState 回调内暗藏副作用（StrictMode 下会执行两次且顺序不可控）
setItems((prev) => {
  const next = [...prev, newItem];
  saveDraftToHost(next); // 严重违规！
  return next;
});

// ✅ 正例：在事件处理器或 reducer 之外显式、单次触发副作用
const next = appendItem(items, newItem);
dispatch({ type: 'ITEM_APPENDED', item: newItem });
await saveDraftToHost(next);
```

### 2.2 渲染性能、I/O 与布局委托

- 严禁引入无限渲染循环（例如渲染期无条件 `setState` 或不稳定的对象引用反复触发依赖）。
- 严禁在 React 组件渲染或同步交互路径中执行同步文件 I/O，否则将直接卡死 UI 主线程。
- 不要重新造轮子去手写自定义字符串像素宽度测量或脆弱的字符截断逻辑；优先交给原生 CSS 布局能力与 `ResizeObserver` 处理自适应裁切与换行。

### 2.3 键盘事件统一收口

- 全局及局部快捷键/按键交互应通过统一的键盘处理抽象层集中管理，而非在零散组件里各自绑定相互冲突的底层监听。
- 统一键盘层需要能够可靠处理**同一 React 渲染帧内顺序到达的多个按键事件**（高频连击或慢速宿主环境下尤其关键），并配合 `useReducer` 顺序归约状态更新，防止连续按键之间彼此覆盖旧快照。

### 2.4 日志卫生

- 生产代码与测试提交中**严禁残留** `console.log`、`console.warn`、`console.error`；所有诊断输出须走结构化日志/错误上报通道。

### 2.5 状态管理、依赖完整与设置单一来源

- **状态初始化必须显式**：如果初始态在加载前确实未知，请显式初始化为 `undefined`（或独立加载态枚举），切勿草率给一个 `true` / `false` 假默认值误导渲染。
- **优先选用 Reducer**：面对多字段联动或有限状态机流转，优先用 `useReducer` 替代一堆松散的 `useState`。
- **严禁关闭 `react-hooks/exhaustive-deps`**：遇到 Hook 依赖告警时，必须从根因修正代码并正确声明全部依赖，绝不靠 eslint-disable 注释掩盖陈旧闭包。
- **清理冗余 `useState`**：逐一审视组件里的每个 `useState`——凡是能从 props 或其他状态在渲染期直接派生计算的值，绝不额外存成一份 state。
- **杜绝陈旧闭包（Stale Closures）**：重点排查异步回调、定时器、保活页（keep-alive）与工作区/节点切换回调是否捕获了上一帧旧值（结合 Mio 要求：切换工作区或节点时必须丢弃过期异步响应）。
- **设置项状态单一来源（Settings Store Pattern）**：
  - 只有当产品 UX **明确包含“未保存草稿 + 显式保存/取消恢复”流程**时，才允许组件在本地 UI state 中暂存待提交的设置修改，并在点击保存时一次性写回 Store / 后端；
  - 如果交互上**不存在未保存草稿与撤回机制**（即改即生效），组件必须直接读取并写入统一的 Settings Store / 后端权威接口，严禁在组件层私自缓存一份待同步镜像状态。

### 2.6 严格节制 `useEffect`

- `useEffect` **绝不应用于同步两个 React 内部状态**，它只应用于真正触及 React 外部世界的副作用（订阅外部流、操作 DOM、与 Tauri/宿主桥接通信、网络请求订阅等）。
- 每写一个 `useEffect`，作者都必须能给出无可辩驳的理由；先依次自问两件事：
  1. 这段逻辑能不能直接放进触发它的**事件处理器**里？
  2. 这个值能不能直接在**渲染期派生计算**出来？
- 确需使用 `useEffect` 时，必须严谨管理依赖数组并配套完整的清理函数（cleanup），防止内存泄漏与过期响应写回。

### 2.7 Context 与 Props 边界

- 避免过深的属性透传（prop drilling）；优先复用或合理扩展既有 Provider，确有必要时再提出新 Provider。
- Provider 仅用于承载全应用或大子树一致共享的横切属性（主题、风格包、认证上下文、活跃会话路由等），不要把高频局部状态塞进全局 Context 引发大面积重渲染。

### 2.8 代码结构与逻辑下沉

- 能用清晰 `switch`（配合穷举校验）表达的多分支状态分发，不要堆砌冗长嵌套的 `if / else if`。
- 保持顶层应用容器（如主 Shell / `App`）高度精简，将复杂状态编排抽离为独立可测的自定义 Hooks。
- 每次新增非纯视觉逻辑前，必须评估该逻辑究竟属于前端视图层，还是应当下沉到内核服务层（Mio Rust `core/`）或统一钩子/运行时系统，**绝不把业务裁决塞进 UI 组件**。

---

## 三、内核与服务层工程准则（Rust Core 对齐）

在 Mio 架构中，所有非 UI 核心能力统一沉淀在 Rust 后端（`core/`）：

- **清晰的服务生命周期与无状态优先**：核心服务应具备明确的初始化、运行与优雅关闭生命周期；尽量保持服务实例无状态，所有持久化状态收敛到中心存储层（Mio 中为 `MioDb` / SQLite 单源存储），不散落私有状态文件。
- **跨服务事件驱动解耦**：服务间异步协作及通知 UI 状态刷新时，优先通过统一事件流 / 失效广播通道（Mio 中的 `/api/v1/*` SSE 失效作用域流与内部事件总线）解耦，避免服务之间为了“通知一下状态变了”而互相紧耦合引用。
- **统一基础基础设施**：
  - 内部诊断日志统一使用结构化日志体系（Rust `tracing`），严禁散落 `println!` / `eprintln!`；
  - 所有外部进程与 Shell 调用必须通过统一受控执行入口与沙箱/路径网关完成，确保一致的超时、取消、权限与错误处理；
  - 文件系统错误必须通过类型化错误判别优雅处理（注意跨平台 `errno` 与 Windows/Unix 路径差异）。
- **统一工具注册与明确模块出口**：新增内置工具须落位统一工具目录（`core/crates/mio-tools`）并在元数据描述符表（`descriptors.rs`）中完整注册十态、并发占用与资源锁，公开服务与类型通过清晰的模块出口统一暴露。

---

## 四、架构边界审计（Package & Module Boundaries）

每次提交与评审都必须对照以下三条硬边界：

1. **逻辑归属铁律（Logic Placement）**：
   - 所有非 UI 核心逻辑（模型编排、Agent 循环、工具执行、安全与权限裁决、Git/文件系统操作、记忆与知识库检索）**必须驻留内核（`core/`）**；
   - 客户端（`desktop/` 与 `android/`）**只能**包含界面组件、交互状态投影、命令行/宿主参数桥接与用户交互逻辑，严禁复制安全裁决或脑补后端级联状态。
2. **环境隔离（Environment Isolation）**：
   - 内核逻辑绝不可假设特定的图形界面、终端形态或操作系统宿主；
   - 内核与用户及宿主能力的全部交互，必须经由稳定协议与抽象边界完成（Mio 中为 `/api/v1/*` HTTP+SSE 契约、确认审批流以及 `PlatformAdapters` trait）。
3. **主动解耦（Decoupling）**：
   - 持续审视模块依赖图：如果模块 A 引入模块 B 仅仅是为了在某件事发生后通知 B，应立刻重构为事件/失效信号驱动，斩断不必要的双向或跨层耦合。

---

## 五、通用设计与交互原则

- **结构化配置优先于泛滥 CLI 参数**：面向用户的常规可配置项应优先收口到结构化配置 Schema 中，而非不断往命令行堆砌零散开关；凡在界面设置弹窗中暴露给用户的配置项，**必须同步更新对应文档**，并准确标注该设置变更是否需要重启生效（`requiresRestart`）。
- **异常重抛防重复记账**：如果下层捕获错误后选择重新向上抛出（rethrow），不要在每一层都重复打印同一条错误日志；由统一错误边界或诊断通道单次记录，保持日志信噪比。
- **快捷键集中注册与跨平台克制**：所有新增快捷键必须在统一快捷键映射表中集中定义并同步文档；谨慎选用依赖 `Meta` 键的组合（注意 macOS / Windows / Linux 行为差异），避开功能键（F1–F12）以及 VSCode 等主流开发工具高频占用的默认快捷键。

---

## 六、TypeScript 严格类型最佳实践

适用于 `desktop/` 与 `website/` 全部 TypeScript 源码与测试代码：

- **`switch` 必须配穷举检查（`checkExhaustive`）**：在每一个对联合类型或枚举进行分发的 `switch` 语句的 `default` 分支调用 `checkExhaustive(x)`（接收 `never` 类型），确保未来新增枚举变体时编译期立即捕获遗漏分支：
  ```typescript
  function checkExhaustive(value: never): never {
    throw new Error(`Unhandled discriminated union member: ${JSON.stringify(value)}`);
  }

  function formatStatus(status: 'idle' | 'running' | 'failed'): string {
    switch (status) {
      case 'idle':
        return '空闲';
      case 'running':
        return '运行中';
      case 'failed':
        return '失败';
      default:
        return checkExhaustive(status);
    }
  }
  ```
- **克制非空断言符（`!`）**：除非编译期无法证明但上下文有绝对数学保证的极个别场景，严禁滥用 `!` 掩盖潜在 `undefined` / `null` 崩溃。
- **严格类型红线（禁用 `any` 与裸 `unknown`）**：
  - 生产与测试代码中**严禁使用 `any`**；
  - `unknown` **仅允许出现在外部不可信输入边界**，并且必须在入口处立即通过类型守卫（type guard）或 Schema 校验器（如 Zod）收窄为精确领域类型，绝不把裸 `unknown` 在业务函数间层层透传。
- **严禁关闭 `@typescript-eslint/no-floating-promises`**：所有异步 Promise 必须明确 `await`、返回给调用方或显式附加错误处理，绝不静默丢弃未捕获异常。
- **克制无谓的可空类型（Nullable）**：非语义上确实存在“缺失态”的字段不要随手标成 `| null | undefined`，避免全链路充斥冗余判空代码并稀释类型表达力。

---

## 七、跨终端与宿主环境兼容性

- **全矩阵环境思维**：任何涉及按键处理、剪贴板、窗口焦点、路径分隔、Shell 命令或终端渲染的改动，都必须评估其在不同终端与宿主环境下的差异表现——包括 VSCode 集成终端、SSH 远程会话、Kitty、macOS 默认 Terminal、iTerm2、Windows Terminal，以及 Mio 的 Windows PowerShell 5.1、Desktop Tauri 2（WebView2）与 Android 宿主环境。改动键盘或终端能力检测时，必须深度集成既有能力探测与按键上下文模块，绝不写脆弱的单环境特判。
- **环境变量继承陷阱（典型案例：`ITERM_SESSION_ID`）**：当用户从 iTerm 终端启动 VSCode 时，子进程会继承父环境中的 `ITERM_SESSION_ID`，尽管当前实际运行界面是 VSCode 集成终端而非 iTerm。切忌单凭某一个可能被父进程遗留继承的环境变量草率推断宿主能力。

---

## 八、代码清理与反过度工程（Anti-AI-Slop）

- **顺手清债与拒绝样板垃圾（Refactoring & Anti-AI-Slop）**：在当前任务触及的模块内，主动消除重复代码、陈旧技术债与无意义的防御性空壳样板（“AI Slop”）；只写被真实需求与契约证明必要的最小清晰实现，不为假想的未来需求提前编造多余抽象层。
- **提示词与上下文敏感度（Prompts Awareness）**：每次修改系统提示词、工具描述、错误文案、日志格式或结构化返回字段时，都要明确意识到这些文本最终会进入 LLM 上下文并直接影响 Agent 决策与整体行为质量——改动后务必回归相关行为与契约验证。
