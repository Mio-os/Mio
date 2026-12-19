# Mio 领域与架构健康评分卡（Quality Score）

> **说明**：借鉴 OpenAI *Harness Engineering* 的 `QUALITY_SCORE.md` 实践，按核心域客观追踪架构健康度、机械锁覆盖率与实测状态，指导后续巡检与熵减优先级。**最后核对**：2026-12-18。

## 1. 领域健康总表

| 领域 / 端 | 评级 | 机械锁覆盖 | 近期实测基线 | 主要薄弱点 / 下一轮优先级 |
|---|---|---|---|---|
| **Rust 正式真核 (`core-rs/`)** | **A** | `cargo clippy --all-targets -D warnings` + `[workspace.lints.clippy]` (`clippy.toml`) + `ast-grep` + 300 Rust DTO / 279 HTTP 路由 100% 覆盖 | 36/36 端到端旅程通过，Wave 1+2 清理完成，全工作区测试绿灯 | 持续消除剩少量长文件（>680 行预警区）与旧兼容路径 |
| **跨端协议与契约 (`docs/specs/`, `tools/`)** | **A** | `docGate` + `contractGate` + `fullSurfaceGate` (100% 覆盖) + `Rust→TS` 单源生成 + 正反例自测 | 300 Rust DTO（297 TS 单源生成，277 Kotlin AST 核验）+ 279 HTTP 路由（263 双核互通）100% 登记，3 库 26 表 238 列黄金快照锁死 | 逐步扩大 Kotlin 端从全量注册到字段级自动生成的覆盖深度 |
| **桌面端外壳 (`desktop/`)** | **A-** | `tsc` + 21 项架构、TS AST 复杂度与单源 DTO 反重复门禁 + `dom-a11y-gate.mjs` + Vitest + 真 Sidecar 互测 | PC 21/21 旅程 + BUG-0023..0035 真机实测全绿，288 Vitest 通过，全部 297 项 TS 线协议 DTO（源自 300 项 Rust DTO 注册表）已切单源生成 | 少量历史组件仍在 480–590 行预警区，需按熵减台账分批拆薄 |
| **JVM 先锋无头核 (`core/`, `server/`)** | **A-** | `architectureBoundaryGate` + `lineGate` + Kotlin `ast-grep` + 1,776 Gradle 单测 + 真二进制互测 | Wave 2 完成 `WorkEnvPlatformBehavior` 零 OS 分支解耦与 11 层嵌套拍平 | 持续保持与 Rust 真核新特性的双向协议/测试同步 |
| **Android Compose 外壳与插头 (`feature/`, `platform/android/`)** | **B+** | `lineGate` + `popoverGate` + Kotlin `ast-grep` + 16KB `.so` 校验 + 真机 `adb` 节点树验证 | 真机 `ZSOVCETOU8RGSO69` 15/15 旅程 + BUG-0036 实测零崩溃 | 部分 ViewModel 与长屏幕组件需持续压降行数与补齐全量 UI 回归单测 |
| **工程 Harness 与自进化 (`tools/`, `.agents/`, `mio-evolver`)** | **A** | Antigravity 4 生命周期物理钩子 + `ast-grep` + `pre-commit` + 熵减 GC + 文档园丁 + QA v3.1 21 轨道全栈测试底座 | 五层 22/22 组件全量落地并经独立裁判复审；QA v3.1 21 轨道（含 Git/文档漂移取证、5 库 WAL 崩溃恢复、本地安全审计、DAG 与留出评测）上线运行 | 随后续模型升级定期跑 `doc_and_harness_gardener.py` 裁剪冗余束缚，并持续借 QA v3.1 轨道闭环双核漂移与长程稳态缺陷 |

## 2. 评分标准（客观标尺）

- **A**：核心不变量有编译期/AST/单源生成机械锁死 + 正反例自测 + 近期真环境端到端全绿，无未闭环 P0/P1 债务。
- **B+ / B**：关键路径有门禁与单测覆盖，但仍有局部超长文件或部分子模块依赖人工/按需回归。
- **C**：仅靠人工自觉或局部正则抽查，存在已知未登记漂移面（**必须立刻排入 `docs/exec-plans/tech-debt-tracker.md`**）。
