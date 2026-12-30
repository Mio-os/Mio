# 技能编写指南（L4 流程与配方技能 & 三层渐进披露）

本指南用于编写、重构或精简 `.agents/skills/<skill-name>/`。若目标仅是静态约束/平台坑，请改读 [write-rule.md](write-rule.md)；若可机械拦死，请改读 [write-hook-or-gate.md](write-hook-or-gate.md)。

## 一、规范分层：机器强校验 vs 写作评审规范

### A. `docGate` 3.0 强校验硬规范（`tools/check_docs_and_contracts.py` 机械拦死）
1. **目录与平铺白名单**：固定为 `.agents/skills/<skill-name>/SKILL.md`，禁止 `.agents/skills/` 顶层散落文件；技能子目录仅允许 `SKILL.md` 与 `references/`、`scripts/`、`assets/`（严禁放 `README.md`/`CHANGELOG.md` 等多余根文件），且 `references/` 仅支持 1 层平铺 `.md` 文件（禁嵌套子目录）；
2. **Frontmatter 与命名**：顶部 YAML frontmatter 闭合，`name` 与目录名完全一致，匹配 `^[a-z][a-z0-9-]{1,63}$`（2–64 字符、小写英文字母开头，工作流技能沿用 `skill-`/`plan-`/`code-`/`check-` 前缀，垂直/通用配方技能采用清晰 kebab-case），且包含非空 `description`；
3. **行数硬上限**：`SKILL.md` 严格 `<= 120` 行（`references/*.md` 不受此 120 行硬限，超 100 行在顶部加 TOC）；
4. **零断链、有效标题锚点与反引号路径存活**：`SKILL.md` 及 `references/*.md` 中所有相对 Markdown 链接、同页/跨页 `#anchor` 标题锚点与反引号仓库路径必须真实存在；
5. **双向 1:1 索引同步**：磁盘全部技能清单必须与 [skill-router](../../skill-router/SKILL.md) 及根 [AGENTS.md](../../../../AGENTS.md) 保持 1:1 双向同步（漏列新技能或残留幽灵技能均直接报错）。

### B. 写作与人工评审规范（不走脆弱正则，评审必查）
1. **语言与图表**：纯中文撰写（保留代码标识符、CLI 命令、路径与工具名原样），严禁留英文对照副本；流程图统一用 Mermaid（不用 Graphviz）；
2. **三阶段零串门**：`plan-*` 不放评审/审计提示词；`code-*` 不放 reviewer/二审提示词；`check-*` 统一收口评审、反掺假、复验与分支收尾，跨阶段一律只写“交棒 `<skill-name>`”；
3. **极瘦主干与防剧透**：`SKILL.md` 正文推荐控制在 **≤ 80 行**（重资料下沉 `references/`）；`description` 仅写触发时机，严禁剧透工作流步骤。

## 二、三层渐进式披露瘦身标准（防注意力稀释）

| 披露层级 | 文件 | 内容边界与篇幅硬目标 |
|---|---|---|
| **Level 1（常驻元数据）** | `SKILL.md` 顶部 YAML | 仅 `name` + `description`（~100 tokens） |
| **Level 2（瘦身主干）** | `SKILL.md` 正文 | **推荐 ≤ 80 行（警戒线 120 行）**。只放触发条件、核心步骤骨架、`<HARD-GATE>` 熔断红线、红旗借口表，以及指向 L3 Rules 和 Level 3 `references/` 的**条件路由指针** |
| **Level 3（按需资料）** | 同目录 `references/*.md` 或独立提示词模板 | 超过 25–30 行的检查清单、派发/评审提示词、语言级代码配方全部下沉此处；主干写明**精确读取条件**（如“仅当排查异步等待时读取 `references/condition-based-waiting.md`”），平时 0 Token |

> **禁止复述 L1/L3 Rules**：Skill 正文绝不抄写 `.agents/rules/*.md` 里的端红线或平台坑，统一用 1 行指针路由过去。

## 三、`description` 发现优化铁律（极其关键）

`description` 决定模型平时是否主动激活该技能：
- **只写触发时机、症状词与中文口语触发词**（“在……时使用”）；
- **严禁在 `description` 里剧透或概括工作流步骤**——一旦剧透步骤，模型会照摘要偷懒跳过读取 `SKILL.md` 正文。

```yaml
# ❌ 错误：剧透了流程步骤
description: 用于 TDD——先写失败测试，跑红，再写最小实现，最后重构。

# ✅ 正确：只写触发时机，迫使模型读正文
description: 在 Mio 中实现任何新功能或修复任何 Bug 时，于编写生产代码之前使用。
```

## 四、按失败形态选写法（不要千篇一律）

| Agent 容易怎么翻车 | 正确写法 | 错误写法 |
|---|---|---|
| **明知故犯 / 压力下偷懒跳步** | `<HARD-GATE>` + 明确禁止项 + 红旗借口表 | 温和劝说（“建议……”“尽量……”） |
| **愿意配合，但产出结构跑偏** | 正向配方或固定模板（拆入 `references/`） | 一长串“不要做 X、不要废话”禁令 |
| **老是漏掉关键检查项** | 结构化**必填槽位**（不适用须显式写 `不适用——原因`） | 段落末尾加一句口头提醒 |
| **依条件分流的行为** | 绑定可观测硬条件（“若改动涉及跨端 DTO，则……”） | 绝对规则再补“除非觉得没必要”豁免尾巴 |

- 严禁模糊豁免词（“除非确实很小”“视情况而定”）；禁止用历史踩坑故事替代通用规则。

## 五、写技能也必须先红后绿（压力验证）与上线清单

纪律类、门禁类或路由类技能修改后，必须按 [pressure-testing.md](pressure-testing.md) 跑高压对比验证，确认无绕过新借口后收口：

- [ ] 目录名与 `name:` 一致且符合 `^[a-z][a-z0-9-]{1,63}$`；`description` 只写触发条件不剧透步骤
- [ ] `SKILL.md` 主干瘦身在预算内（≤ 80–120 行），重资料已下沉 `references/` 且静态约束已路由至 L1/L3 Rules
- [ ] 纯中文、零三阶段串门、零相对断链与死锚点、零跨平台 bash 垃圾命令
- [ ] 若新增或更名了技能，已同步更新 [skill-router](../../skill-router/SKILL.md) 与根 `AGENTS.md`
- [ ] 纪律/路由类已完成 [pressure-testing.md](pressure-testing.md) 验证
- [ ] 实跑 `python tools/check_docs_and_contracts.py --docs; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; python tools/test_doc_gate.py` 退出码 `0`
