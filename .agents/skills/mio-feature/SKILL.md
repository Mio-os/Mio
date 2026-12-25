---
name: mio-feature
description: >-
  Use whenever designing or implementing a new feature, adding a host capability or
  adapter, refactoring cross-module interfaces, or executing any multi-file engineering
  task in Mio.
---

# Mio 功能研发工作流（Feature Engineering Workflow）

开发新功能、扩展平台能力或进行跨模块重构时，按以下六个阶段推进，并严格遵守**范围锁与视觉冻结**原则：
- **禁止越界修改**：只修改完成用户本次明确需求所必需的文件；严禁顺手改造未提及的业务页面或组件。
- **视觉冻结**：凡非用户明确要求改外观的任务（如性能优化、底层解耦、逻辑修复），**必须保持既有 UI 尺寸、间距、圆角、配色与布局像素级不变**，禁止调用任何外部第三方 UI 设计/审计技能擅自更改界面。

## 1. 核对已定案架构与外部技术调研（Locked Invariants & External Research）

- **先核对本仓定案基石**：动工或出方案前，先确认根 [AGENTS.md](../../../AGENTS.md) 第 1 节与目标子目录 `AGENTS.md`（如 [feature/chat/AGENTS.md](../../../feature/chat/AGENTS.md)）中的已定案架构。**外部通用教程（如网上建议聊天列表用 `reverseLayout = true`）绝不可用于推翻本仓已定案架构**。
- **联网查底层机制与最新 API**：使用联网检索查阅最新的官方文档、协议标准与底层平台行为（如 Compose 绘制缓存机制、Tauri 2 API、上游协议规范），不依赖模型静态记忆盲猜 API。

## 2. 源码契合度与抽象边界评估（Codebase & Boundary Assessment）

结合仓库现有实现做综合评估，明确模块化边界：
- **优先复用既有契约**：检查现有线协议（[contracts.json](../../../docs/specs/contracts.json)）、核心接口（`PlatformAdapters`、`Tool` Trait）与双端既有公共组件是否已提供标准接入点。
- **合理划分接口与私有实现**：
  - 跨层通信边界或存在 ≥ 2 种可替换实现的模块，定义最小化的接口契约，禁止在调用方硬编码具体实现分支。
  - 单一模块或单一组件独有的内部状态、数据结构与局部几何参数保持模块内私有封装，不向全局契约泄漏。
- **保持完整能力暴露**：功能实现对齐宿主系统的真实可达能力；执行安全通过独立的权限模型（`PLAN` / `GUARDED` / `FULL`、工作区信任、节点鉴权）控制，不在业务功能层预设冗余限制。

## 3. 编写设计简报与前置评审（Design Spec & Pre-Implementation Review）

- 在 [docs/plans/](../../../docs/plans/README.md) 下编写简明设计简报（明确目标、接口定义、**严格限制的触及文件范围**、分阶段划分与验收准则）。
- 涉及跨端协议、数据库表结构或任何可见 UI 交互变化时，先与用户确认方案再开始编码。

## 4. 分阶段实现与增量编译（Staged Implementation & Incremental Build）

将实现拆分为逻辑自洽的连续阶段（例如：阶段 1 数据模型与接口契约 → 阶段 2 Rust 核心逻辑与单测 → 阶段 3 客户端接入）：
- **逐阶段编译验证**：每完成一个阶段，立即运行该阶段对应模块的编译器检查与定向单元测试，通过后再推进下一阶段。

## 5. 全仓构建与门禁校验（Full-Repository Verification）

全部阶段开发完成后，对受影响及关联端执行完整的编译、测试与静态门禁，验证模块组装后无跨端破坏：

```powershell
# 1. 文档、跨端机器契约与代码卫生门禁
python tools/check_docs_and_contracts.py
python tools/test_gates.py
python tools/test_doc_gate.py

# 2. Rust 核心全 Workspace 编译、测试与静态检查
cd core-rs; cargo test --workspace; cargo clippy --workspace --all-targets -- -D warnings

# 3. Android 全量编译、单测与架构门禁
./gradlew :app:compileDebugKotlin :core:remote:test lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate

# 4. Desktop / Web 类型检查、架构门禁、单测与生产构建
cd desktop; pnpm check; pnpm build
```

## 6. 限定范围的缺陷审查（Diff-Scoped Audit，最多 2 轮）

全量编译通过后，对**本次改动的代码（`git diff`）**做精准复核（严禁陷入全仓漫游挑刺的死循环）：

1. **审查范围硬边界**：
   - **仅审查本次任务目标与本次 `git diff` 修改的文件**，禁止扫描和挑剔与本次需求无关的既有页面或历史代码。
   - **仅修复客观硬故障**：编译/类型错误、运行期崩溃、并发死锁或句柄/进程泄漏、数据错乱、多节点 `nodeId` 串台、能力表漏门控，或本次改动意外破坏原有视觉外观的回归。
   - **严禁主观扩写**：禁止在审查阶段追加未被要求的 UI 样式调整、禁止强套通用触控热区（如 44px/48dp）或极端大字号折行去破坏原有紧凑布局、禁止到处塞冗余提示条或关闭按钮。
2. **轮次上限（最多 2 轮封顶）**：
   - 若第 1 轮在本次 `git diff` 中发现客观硬故障，修复并补齐测试后做第 2 轮确认即收口，**禁止无限循环派发 `research` 子代理**。
3. **文档同步与提交**：清理 `docs/plans/` 下的临时简报，同步更新 `docs/` 对应模块的现态文档，运行 `python tools/check_docs_and_contracts.py` 通过后执行本地 `git commit`。
