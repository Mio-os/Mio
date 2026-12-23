---
name: mio-feature
description: >-
  Use whenever designing or implementing a new feature, adding a host capability or
  adapter, refactoring cross-module interfaces, or executing any multi-file engineering
  task in Mio.
---

# Mio 功能研发与零缺陷收敛工作流（Feature Engineering Workflow）

开发新功能、扩展平台能力或进行跨模块重构时，按以下六个阶段顺序推进，不得跳过前置调研与分阶段编译直接批量改代码。

## 1. 外部技术调研（External Research）

- 动工前必须使用联网检索查阅最新的官方文档、协议标准、框架 API 变更及成熟开源实现，不依赖模型训练记忆推断外部接口或系统行为。
- 重点核实目标平台（Rust 生态、Android SDK / Jetpack Compose、Tauri 2 / React 19、上游 LLM / MCP 协议）的现行标准做法与已知边界问题。

## 2. 源码契合度与抽象边界评估（Codebase & Boundary Assessment）

结合仓库现有实现做综合评估，明确模块化边界：
- **优先复用既有契约**：检查现有线协议（[contracts.json](../../../docs/specs/contracts.json)）、核心接口（`PlatformAdapters`、`Tool` Trait）与双端设计系统（`:client:designsystem`、`@/designsystem`）是否已提供标准接入点。
- **合理划分接口与私有实现**：
  - 跨层通信边界（核心运行时 ↔ 客户端、公共核心 ↔ 操作系统适配层、业务视图 ↔ 主题与公共控件）或存在 ≥ 2 种可替换实现的模块，必须定义清晰、最小化的接口契约，禁止在调用方硬编码具体实现分支。
  - 单一模块或单一组件独有的内部状态、数据结构与局部几何参数必须保持模块内私有封装，避免向全局契约泄漏或做无实际消费者的过度抽象。
- **保持完整能力暴露**：功能实现应充分对齐宿主系统的真实可达能力；执行安全通过独立的权限模型（`PLAN` / `GUARDED` / `FULL`、工作区信任、节点鉴权）控制，不在业务功能层预设冗余限制。

## 3. 编写设计简报与前置评审（Design Spec & Pre-Implementation Review）

- 在 [docs/plans/](../../../docs/plans/README.md) 下编写简明的设计简报（明确目标、接口定义、私有封装范围、触及文件清单、分阶段划分与验收准则）。
- 编码前二次审视该方案：确认接口是否足够正交简洁、是否破坏 `nodeCapabilities` / `shellCapabilities` 分离或多节点 `nodeId` 隔离。涉及跨端协议、数据库表结构或交互流调整时，先与用户对齐方案再开始编码。

## 4. 分阶段实现与增量编译（Staged Implementation & Incremental Build）

将实现拆分为逻辑自洽的连续阶段（例如：阶段 1 数据模型与接口契约 → 阶段 2 Rust 核心逻辑与单测 → 阶段 3 Android / Desktop 客户端接入）：
- **逐阶段编译验证**：每完成一个阶段，立即运行该阶段对应模块的编译器检查与定向单元测试。
- 当前阶段存在编译错误或测试失败时，必须在进入下一阶段前就地修复。

## 5. 全仓全量构建与校验（Full-Repository Verification）

全部阶段开发完成后，必须对全仓各目标执行完整的编译、测试与静态门禁，验证模块组装后无跨端破坏（不仅限于本次修改的子包）：

```powershell
# 1. 文档、跨端机器契约与代码卫生门禁
python tools/check_docs_and_contracts.py
python tools/test_gates.py
python tools/test_doc_gate.py

# 2. Rust 核心全 Workspace 编译、测试与静态检查
cd core-rs; cargo test --workspace; cargo clippy --workspace --all-targets -- -D warnings

# 3. Android 全量编译、单测与架构/UI 门禁
./gradlew :app:compileDebugKotlin :core:remote:test lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate

# 4. Desktop / Web 类型检查、架构门禁、单测与生产构建
cd desktop; pnpm check; pnpm build
```
*(若触及 `website/`，同步执行 `cd website; pnpm.cmd test; pnpm.cmd build`。)*

## 6. 多轮缺陷审查与零问题收敛（Iterative Audit Until Zero Findings）

全量编译通过后，严禁立即提交，必须进入**多轮审查—修复收敛循环**：

1. **全盘缺陷审查**：对照以下维度审视全部变更（复杂任务可启动独立上下文的 `research` 或 `self` 子代理执行交叉审查）：
   - 错误处理是否完备（有无吞错、未捕获异步异常、子进程 `stderr` 丢失或非 ASCII 字符串切片隐患）；
   - 资源生命周期与并发安全（取消令牌响应、子进程/句柄清理、锁顺序与竞态保护）；
   - 多节点 `nodeId` 状态隔离与 `nodeCapabilities` / `shellCapabilities` 门控准确性；
   - 是否存在绕过公共接口的硬编码分支，或将私有细节泄漏至全局配置；
   - UI 浅色/深色主题、尺寸令牌、`1.3x` 字体放缩与窄视口兼容性。
2. **收敛放行条件（Clean-Pass Rule）**：
   - 若本轮审查发现 **≥ 1 个缺陷**：修复根因 → 补充回归测试 → 重新执行编译与验证 → **必须开启下一轮全新的完整审查**。
   - 仅当**完整执行新一轮审查且发现的问题数为 0** 时，方可判定收敛完成。
3. **文档同步与提交**：清理 `docs/plans/` 下的临时设计简报，同步更新 `docs/` 对应模块的权威现态文档，再次确认 `python tools/check_docs_and_contracts.py` 通过后执行本地 `git commit`。
