# Rust 深度代码评审、通用评审支柱与重复轮子猎杀指南（四厂原典全量移植）

> 原文移植自 OpenAI Codex `codex-rust-review.md`、Google Gemini CLI `code-reviewer/SKILL.md` 与 `review-duplication/SKILL.md`，已按 Mio 的 Rust（`core/crates/*`）与三端工程结构适配，**全文零删减**。

## 目录
- [一、通用代码评审七大支柱与输出规范](#一通用代码评审七大支柱与输出规范)
- [二、Rust 专项评审准则与整对象深相等测试范本](#二rust-专项评审准则与整对象深相等测试范本)
- [三、代码重复与重复造轮子猎杀工作流](#三代码重复与重复造轮子猎杀工作流)

---

## 一、通用代码评审七大支柱与输出规范

### 1. 准备阶段
- **远端 PR**：先检出或拉取完整 PR 元数据（`gh pr view` / `gh pr diff`），读完描述、既有评审讨论与自动化检查状态。
- **本地改动**：先核对 `git status` 明确已暂存、未暂存与新增文件，通读完整非截断 `git diff`（涵盖全部生产文件与测试文件）。

### 2. 七大深度审查支柱
1. **正确性（Correctness）**：代码是否真正兑现声明的目标？是否存在逻辑漏洞、状态机死角或静默错误？
2. **可维护性（Maintainability）**：结构是否清晰模块化，是否遵循项目既有设计模式与单一职责，未来修改是否容易牵一发动全身？
3. **可读性（Readability）**：命名是否准确、注释是否解释“为什么”而非复述代码、是否符合各端风格规范？
4. **效率与资源（Efficiency）**：是否引入明显性能瓶颈、热路径重复分配、无界缓存、多余 `O(N)` IO/锁争用或资源泄漏？
5. **安全性（Security）**：是否存在越权、路径穿越、软链逃逸、命令/提示词注入、XSS、不安全反序列化或凭据泄漏？
6. **边界条件与错误处理（Edge Cases & Error Handling）**：空值、并发取消、超时、跨平台差异与错误传播是否完整且 Fail-Closed？
7. **可测试性（Testability）**：即使现有检查全绿，新增/修改逻辑是否真正被真入口测试覆盖？需要补充哪些负向与边界用例？

### 3. 反馈结构与沟通纪律
- 简洁直接：先给 1–2 句改动概要，再按严重度列出问题，末尾给明确裁决（`APPROVED` / `CHANGES_REQUESTED`）；
- 每条修改请求都必须说明**为什么**需要修改，并附可执行建议；禁止空洞客套。

---

## 二、Rust 专项评审准则与整对象深相等测试范本

### 1. 通用 PR 原则
- **必须交代动机（Motivation）**：若 PR/变更说明未解释“为什么这样改”，直接指出；若能从代码推断出动机，直接给出建议说明文案。
- **单概念职责（One Conceptual Thing）**：每个 PR 理想上只做一件概念上的事；如果同时混杂大范围重构与新特性，要求拆分重构为独立前置 PR，降低审查与回滚风险。
- **警惕重复代码**：发现新增逻辑与仓库已有函数重复时，直接指出应复用的既有位置与重构方案。

### 2. Rust 工作区与文件组织（适配 Mio `core/`）
- **Crate 归属边界**：`core/crates/*` 每个 crate 各司其职（`mio-model` / `mio-db` / `mio-knowledge` / `mio-llm` / `mio-prompt` / `mio-tools` / `mio-plugin` / `mio-kernel` / `mio-server` / `mio-ffi`）；若新代码放错 crate 或把非核心共享逻辑塞进臃肿大 crate，必须点出正确归属。
- **保持核心精炼**：尽量防止核心执行循环 crate 无节制膨胀，可复用的通用模型/协议/辅助逻辑应沉淀至对应底层 crate；警惕超大单文件，及时建议按职责拆分。
- **倒金字塔文件结构（Inverted Pyramid）**：Rust 源文件应把**公开 API（`pub` 结构体、trait、函数）放在文件顶部**，内部私有辅助函数放在下方，让读者自上而下先看契约再看细节。

### 3. Rust 测试断言铁律：整对象深相等 vs 零碎字段比对

**单元测试同时是“可执行的文档”。** 优先用单次整对象深相等断言（`pretty_assertions::assert_eq!`），严禁写成冗长易漏的零碎字段比对（piecemeal comparisons）——零碎比对既冗长又容易在结构体新增字段时静默漏检回归。

假设有以下枚举定义：

```rust
#[derive(Debug, PartialEq)]
enum Message {
    Request {
        id: String,
        method: String,
        params: Option<serde_json::Value>,
    },
    Notification {
        method: String,
        params: Option<serde_json::Value>,
    },
}
```

**❌ 反例：零碎字段比对（Piecemeal Comparison）**

```rust
#[test]
fn test_get_latest_messages() {
    let messages = get_latest_messages();
    assert_eq!(messages.len(), 2);

    let m0 = &messages[0];
    match m0 {
        Message::Request { id, method, params } => {
            assert_eq!(id, "123");
            assert_eq!(method, "subscribe");
            assert_eq!(
                *params,
                Some(json!({
                    "conversation_id": "x42z86"
                }))
            )
        }
        Message::Notification { .. } => {
            panic!("expected Request");
        }
    }

    let m1 = &messages[1];
    match m1 {
        Message::Request { .. } => {
            panic!("expected Notification");
        }
        Message::Notification { method, params } => {
            assert_eq!(method, "log");
            assert_eq!(
                *params,
                Some(json!({
                    "level": "info",
                    "message": "subscribed"
                }))
            )
        }
    }
}
```

**✅ 正例：单次整对象深相等（Deep Comparison）**

```rust
use pretty_assertions::assert_eq;

#[test]
fn test_get_latest_messages() {
    let messages = get_latest_messages();

    assert_eq!(
        vec![
            Message::Request {
                id: "123".to_string(),
                method: "subscribe".to_string(),
                params: Some(json!({
                    "conversation_id": "x42z86"
                })),
            },
            Message::Notification {
                method: "log".to_string(),
                params: Some(json!({
                    "level": "info",
                    "message": "subscribed"
                })),
            },
        ],
        messages,
    );
}
```

### 4. Rust 实战战术检查项
- **严禁滥用 `unsafe`**（除非直接对接无安全封装的 OS API）：尤其警惕在测试或业务中用 `unsafe { std::env::set_var(...) }` 传配置——这在多线程并发测试下已多次引发数据竞争，必须改为显式参数或结构体配置注入。
- **善用小枚举与 Newtype 模式**：在不显著增加认知负荷和代码量的前提下，鼓励用小枚举（替代魔数/布尔组合）与 Newtype（替代裸 `String`/`u64`）提升类型安全与可读性。
- **地道 Rust 习惯用法**：给出具体改进建议（例如优先使用尾表达式而非多余 `return`、利用 `?` 与组合子减少嵌套）。
- **`Cargo.toml` 整洁度**：修改 `Cargo.toml` 时保持依赖列表**按字母序排列**，并核查新依赖是否放对了节（`[dependencies]` vs `[dev-dependencies]` vs `[target.'cfg(...)'.dependencies]`）。
- **视觉变更附截图/录屏**：涉及 Android / Desktop UI 呈现的变更，建议在说明中附上前后对比截图或验证录屏。

---

## 三、代码重复与重复造轮子猎杀工作流

在结束任何代码评审前，按以下 5 步主动排查重复逻辑、重造轮子与绕过既有共享工具：

### 第 1 步：剥离业务外衣，提取核心力学
审视新增代码引入的核心算法、工具函数、通用数据结构或 UI 组件，透过具体业务名看到其底层通用能力（如日期格式化、路径规范化、防抖节流、安全删树、流式缓冲、弹窗锚定）。

### 第 2 步：推演既有归属路径并追踪第三方依赖
结合 Mio 模块地图，反推该能力如果早已存在会落在哪里：
- **Rust 共享层**：`core/crates/mio-model/`、`core/crates/mio-tools/`、`core/crates/mio-db/`
- **Android 共享层**：`android/api/*`、`android/client/*`、`android/platform/*`
- **Desktop 共享层**：`desktop/src/shared/`、`desktop/src/api/`、`desktop/src/designsystem/`
- **追踪第三方依赖**：若改动新引入了一个工具库或依赖包，先搜索仓库当前是否已有该库的封装层或同类依赖（检查 `Cargo.toml` / `package.json` / `libs.versions.toml`），避免同一项目混用两套功能重叠的库或手写标准库已提供的能力。

### 第 3 步：五维检索向量全仓猎杀（大范围可派只读子代理）
简单单点确认直接本地检索；面对跨模块开放式查重时，派发只读 `research` 子代理携带以下 **5 条具体检索气味向量**：
1. **结构相似性（Structural Similarity）**：现有代码是否已在别处调用了相同底层 API（如 `Intl.DateTimeFormat`、`WeightedLruCache`、`canonicalize`、`setTimeout`）？
2. **命名模式（Naming Conventions）**：是否存在同命名族符号（如 `*Format*`、`*Debounce*`、`*Guard*`、`*Codec*`）？
3. **注释与文档关键词（Comments & Documentation）**：PR 注释或说明里的核心概念词是否已在仓内其他注释中出现？
4. **架构归口点（Architectural Fit）**：这类通用逻辑当前在仓库中集中放在哪个权威模块？
5. **具体重构落法（Refactoring Guidance）**：明确给出“新代码如何改写才能直接复用既有符号”，而非只喊一句“这里好像重复了”。

### 第 4 步：对照项目最佳实践
核对新代码是否绕开了既有统一规范：
- **错误处理**：是否使用了统一的错误码/错误类型与日志通道？
- **状态管理**：是否绕开了既有 Store/ViewModel/SSE 失效订阅机制？
- **视觉样式**：是否硬编码颜色、间距或 `z-index` 而绕过了 StylePack 与设计令牌？

### 第 5 步：输出高可执行性的复用评审意见
发现重复轮子或绕过既有实践时，评审意见必须包含三要素：
1. **指明真源位置**：给出精确相对路径与目标符号名（函数/组件/类）；
2. **给出替换示例**：贴出简短清晰的导入与调用替换代码段；
3. **说明复用价值**：点明复用带来的维护一致性、既有边界修复与防漂移收益。
