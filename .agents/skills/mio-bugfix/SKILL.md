---
name: mio-bugfix
description: >-
  Use whenever investigating bugs, fixing regressions, closing code-review findings,
  or recording engineering lessons after user corrections in Mio.
---

# Mio 缺陷排查、根因修复与经验分流技能

排查 Bug、修复复核缺陷或被用户指出共性失误时，默认按以下 4 步自动完成闭环（**无需停下来反问用户“要不要补门禁 / 要不要记文档”**）。

## 1. 先写必红复现用例

- 先用最小测试稳定复现故障（修复前必红、修复后必绿）。
- 跨语言 JSON 解码、SQLite 迁移、SSE 竞态、子进程取消等边界问题，优先补进零 Mock 真实边界测试（如 `RustServerWireContractTest.kt`、`sidecarWireContract.test.ts` 或 `core-rs` 集成测试），不要只改假 Mock 自证。

## 2. 在已定案架构内修根因（严禁推翻系统基石）

- **严禁触碰或提议推翻「已定案架构」**：根 [AGENTS.md](../../../AGENTS.md) 第 1 节与子模块规约（如 [feature/chat/AGENTS.md](../../../feature/chat/AGENTS.md)）列出的定案基石（如聊天**正向列表 `reverseLayout = false`**、**既有 `ScrollPhase` + `MessageScrollController` + `StickToBottomSpring` 追底状态机**、6 类拍平 `ChatTimelineRow`、UI 紧凑尺寸设计、双能力表等）**绝对不可推翻，甚至不允许在排查方案中提议替换**。
- **三补丁止损的正确边界**：当同一 Bug 多次修补未果时，意味着之前的修补没抓到**现有架构下的真实物理瓶颈**（例如主线程某帧 `draw` 阴影耗时 37ms、流式切片条件被死代码短路、收尾动画与追底弹簧逐帧冲突），应结合日志与源码定位该具体根因，**绝不是借口推翻既有架构重造轮子**。
- **全仓同类清零（仅限客观代码漏洞，严禁扩散改 UI）**：修完明确的崩溃、安全漏洞、资源泄漏或吞错后，用正则或 AST 搜索全仓是否存在相同底层代码隐患一并修复；**但对于 UI 布局、尺寸或业务交互调整，严格限制在用户点名的页面内，禁止跨页面批量扩散修改**。

## 3. 经验按类型分流沉淀（禁止乱糊根 `AGENTS.md`）

为了让后续会话不再犯同类错、同时保持文档清爽不膨胀，按下面三路分流存放经验：

| 经验类型 | 沉淀位置 | 写法要求 |
|---|---|---|
| **能被静态扫描抓到的代码坏模式**（如吞错、裸色值、禁用 API、大小写裸比对） | [hygiene_gate.py](../../../tools/hygiene_gate.py)、[dimens_gate.py](../../../tools/dimens_gate.py) 或 [check-gates.mjs](../../../desktop/scripts/check-gates.mjs) | 报错文案直接告诉调用者“错在哪、该换哪个原语”，并同步在 [test_gates.py](../../../tools/test_gates.py) 补正例（绿）+ 反例（红）自测 |
| **某类开发任务容易漏掉的操作步骤或组件选型**（如改 UI 用错弹窗、改表漏跑互测） | 对应的 `.agents/skills/<skill>/SKILL.md` | 在对应步骤补一句清晰的检查项，保持技能短小可执行 |
| **静态脚本抓不到的运行期 / 第三方协议 / OS 隐性陷阱** | [docs/guides/pitfalls.md](../../../docs/guides/pitfalls.md) 对应分类 | 合并进已有错因分类，控制在 **2～4 行短句**（问题成因 → 正确做法 → 关键源码/测试链接），**严禁把整次提交的几十处修改流水账塞成几千字长段落** |

> 根 [AGENTS.md](../../../AGENTS.md) 仅保留全局路由与 4 条顶层架构边界，非全局结构变更不要往根文件追加细碎规则。

## 4. 验证收尾

运行受影响模块的测试，以及：

```powershell
python tools/check_docs_and_contracts.py
python tools/test_gates.py
```
