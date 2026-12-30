# 实施方案固定模板（会话 Artifact）

保存位置：`<appDataDir>\brain\<conversation-id>\<topic>_plan.md`（严禁入仓库 `docs/`）。

```markdown
# [功能/修复名称] 实施方案

**目标**：[一句话说明交付物]
**关联文档**：设计 Artifact `[路径]` · 架构契约 Artifact `[路径]`
**适用规则**：`.agents/rules/global-redlines.md` + 对应端规则（`rust-core.md` / `android-ui.md` / `android-testing.md` / `desktop-ui.md`）

## 全局约束
- [逐条列出硬约束、契约文件、并行提交策略与门禁命令]

## 终态完成标准（DoD）归属映射（来自 `plan-spec` 第 7 槽）
- [D1（终态指标与覆盖范围）] → 归属 Task N（允许豁免：`无` / `精确范围`）

## 前置测试题归属映射（来自 `plan-spec`）
- [T01（正向/边界/敌对）] → 归属 Task N（真入口：`...`）

---

### Task N：[组件或能力名称]

**涉及文件：**
- 新建 / 修改：`精确路径`（修改须标行段或目标符号）
- 测试：`精确测试文件路径`

**接口契约：**
- 消费（Consumes）：[依赖前置任务的精确函数/类型/DTO 签名]
- 产出（Produces）：[供后续任务调用的精确函数/类型/DTO 签名]

- [ ] **Step 1：按 `code-tdd` 编写失败的真入口测试**
  写明测试名、真实入口与核心断言（含规格定死的精确值与负向用例）。
- [ ] **Step 2：运行测试确认失败（RED）**
  运行命令（Windows PowerShell 5.1 语法）+ 预期失败特征。
- [ ] **Step 3：在 `精确路径` 实现 `精确签名`**
  写明关键实现取舍与规格定死的常量/文案。
- [ ] **Step 4：运行测试与对应门禁确认通过（GREEN）**
  精确命令（Android 每个测试任务后必单独附 `--rerun`；5 大门禁无增量缓存默认全量执行）+ 预期通过标准。
- [ ] **Step 5：提交 / 移交验收**
  串行：`git add -N -- <新文件>; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; git commit --only -m "..." -- <显式清单>`；
  多轨并行：子代理不提交，回报主控汇总后按序显式提交；关键任务交棒 `check-review-ask`。

---

### Final Wave：独立只读复检、反掺假核销与无缓存终验（Standard / Deep 必填，禁省）

- [ ] **Step 1：独立一审（`check-review-ask`）**
  派发全新只读 `research` 子代理（`Code Reviewer`）审阅**全部生产 + 测试文件非截断净 Diff**；有意见走 `check-review-reply` 核实修复并派全新 `Incremental Re-Reviewer` 独立二审至 `APPROVED`。
- [ ] **Step 2：深度反掺假全分母核销（Deep 必填，`check-anti-faking`）**
  派发独立只读 `Goal-Fulfillment Auditor` 脱离 Diff 核销 `plan-spec` 第 7 槽 DoD 至 `GOAL_FULFILLED`。
- [ ] **Step 3：无缓存全量终验（`check-verify`）**
  在最终代码树实跑受影响端全部门禁与测试（附 4 字段复检账单与 `Verified / Not run` 诚实披露），再按需交棒 `check-branch`。
```
