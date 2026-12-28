---
name: plan-tasks
description: 在 Mio 设计方案与架构契约获批后、动手编写生产代码之前，需要将工作拆解为可独立验证的任务清单时使用。
---

# Mio 任务拆解与执行交接

**核心原则：把执行者无法替你拍板的决策全部钉死（文件、精确签名、契约常量、真入口测试题与验证命令），拆成一口吃得下的独立任务。**

## 一、落盘与颗粒度标准

- **保存位置**：写入会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_plan.md`），严禁写入 `docs/superpowers/`；彼此独立的子系统拆为多份独立计划。
- **颗粒度控制**：每个任务是自带真入口测试闭环的最小交付单元，将必需的 `docs/specs/` 同步与脚手架并入依赖它的任务；避免将连续同构的机械小改动拆得过碎导致后续反复冷启上下文。
- **编写格式**：读取并按 [references/plan-template.md](references/plan-template.md) 撰写（多轨并行任务须在模板中标明“子代理不直接 commit，由主控按显式路径统一提交”）。

## 二、落盘前 5 项自检（亲自执行，不跳过）

1. **全覆盖**：设计稿、`plan-spec` 每条约束与每道前置测试题均已映射到具体 Task，零漏项；
2. **零歧义且不抄实现**：扫掉“待定 / 处理边缘情况”等空话，同时不把整份代码体抄成冗长剧本；
3. **签名与契约一致**：前后 Task 的函数名、参数类型、JSON 字段与错误码完全对齐；
4. **环境与模块合规**：全为 Windows PowerShell 5.1 语法（Android 测试/门禁每个任务后附 `--rerun`），严守 `.agents/rules/` 模块边界；
5. **三阶段零串门**：任务内仅指明交棒 `check-review-ask` / `check-anti-faking` / `check-verify`，不私写重复评审规则。

## 三、执行交接

自检完毕将计划 Artifact 交用户确认，再请用户选定执行方式（若用户已指定则直接确认范围）：
- **单会话逐步实现（`code-execute`）**：任务少、上下文强耦合时使用；
- **子代理分任务 / 多轨并行（`code-subagent`）**：多任务或 Rust / Desktop / Android 跨端并行时使用。
