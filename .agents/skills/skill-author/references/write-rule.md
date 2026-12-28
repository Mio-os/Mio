# 规则编写指南（L1 全局规则 & L2 作用域规则）

本指南用于编写和维护 `AGENTS.md`、`CLAUDE.md` 与 `.agents/rules/*.md`。若目标是多步骤流程而非静态约束，请改读 [write-skill.md](write-skill.md)；若可用脚本 100% 拦死，请改读 [write-hook-or-gate.md](write-hook-or-gate.md)。

## 一、载体与触发机制选型（Antigravity 实测规范）

| 文件位置 | YAML `trigger` | 加载时机与成本 | 适用内容 | 行数预算 |
|---|---|---|---|---|
| `AGENTS.md` / `CLAUDE.md` | 无需 frontmatter | 根目录常驻加载（`CLAUDE.md` 受 `docGate` 硬限 ≤ 100 行） | 项目总览、40-20-40 路由入口、常用命令、核心文档索引；**绝不堆砌具体编码细则** | ≤ 40–60 行（上限 100 行） |
| `.agents/rules/global-redlines.md` | `trigger: always_on` | **每轮无条件注入**（共享全局 20,000 token 预算，超预算会被降级为指针） | 仅放全仓任意任务都无条件成立的宪法红线与全局通用操作底线（单条 ≤ 2 行） | ≤ 30 行（≤ 10 条） |
| `.agents/rules/<domain>.md` | `trigger: glob`（附 `globs: "..."`） | 仅当触及匹配路径文件时自动加载，且底层路径去重；未命中 = **0 Token** | 严格绑定文件路径的端/类型硬约束（如 `core/**`、`android/**/*Test*.kt`） | ≤ 50–60 行 |
| `.agents/rules/<domain>.md` | `trigger: model_decision`（附 `description:`） | 初始仅露 1 行路径+简介，模型按需读取；未命中 = **0 Token** | 跨越多个目录或需按语义意图判定的领域架构红线 | ≤ 50–60 行 |

### Frontmatter 标准写法

```yaml
# L1 全局常驻（仅 global-redlines.md 使用）
---
trigger: always_on
---

# L2 路径自动触发（globs 含 * 时必须加双引号防 YAML 解析异常）
---
trigger: glob
globs: "android/**/*Test*.kt, android/**/src/test*/**"
description: 编写、修改或调试 Mio Android 单测与 Robolectric 测试时必须遵循的平台陷阱与防死锁红线。
---

# L2 语义按需触发
---
trigger: model_decision
description: 编写、修改或审查 Mio Rust 后端（core/）代码时必须遵循的架构、安全边界与并发红线。
---
```

## 二、何时建新 Rule 文件 vs 并入现有 Rule

- **并入现有 Rule**：新约束与已有某端规则属于同一触发范围，且并入后该文件仍 ≤ 50–60 行；
- **新建独立 Rule**：触发场景与现有 Rule 正交（例如「写 Android 业务 UI」不需要看「Android 单测 DataStore/Robolectric 坑」，独立为 `android-testing.md` 可让非测试任务 0 Token 负担），或单文件逼近 60 行注意力警戒线；
- **目录级 `AGENTS.md`**：仅当某个独立子工程（如 `website/`）需要脱离根规则的自洽说明时才在子目录放置，平时统一收口在 `.agents/rules/` 便于集中治理。

## 三、高质量规则条文写法

1. **只写静态不变事实（What / Never），不写长步骤（How）**：每条规则必须是可独立判真的约束或平台事实；多步骤排障或编排流程放进 L3 Skill。
2. **禁令三要素**：每条硬禁止必须写清 **禁止什么 + 唯一合规替代 + 对应门禁/测试（若有）**，禁用空洞口号（如“保证代码健壮”）。
3. **零模糊豁免词，零踩坑流水账**：禁止写“一般而言”“除非太小”“上次 X 任务踩过坑所以……”，直接沉淀为无歧义的通用工程条文。
4. **单源声明，供 Skill 指针引用**：规则内给每个小节起清晰短标题，方便 L3 Skill 用 1 行相对链接或路径直接路由过来，杜绝跨文件复制。

## 四、验收自检

- [ ] 确属静态约束而非多步骤流程，且无法直接下沉为 L0 物理卡口
- [ ] `trigger` 选型最小化（能用 `glob` / `model_decision` 的绝不用 `always_on`）
- [ ] 无模糊豁免词，行数在注意力预算内（`global-redlines.md` ≤ 30 行，领域 Rule ≤ 60 行，`CLAUDE.md` ≤ 100 行）
- [ ] 全仓 `.agents/skills/` 中已删除与本条重复的全文复述，改为单行路由指针
- [ ] 实跑 `python tools/check_docs_and_contracts.py --docs` 与 `python tools/test_doc_gate.py` 退出码 `0`
