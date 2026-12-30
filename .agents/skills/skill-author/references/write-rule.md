# 规则编写指南（L1 根宪法 & L3 静态不变量规则）

本指南用于编写和维护 `AGENTS.md`、`CLAUDE.md` 与 `.agents/rules/*.md`。若目标是多步骤流程而非静态约束，请改读 [write-skill.md](write-skill.md)；若可用脚本 100% 拦死，请改读 [write-hook-or-gate.md](write-hook-or-gate.md)。

## 一、载体与触发机制选型（Antigravity 实测规范）

| 文件位置 | YAML `trigger` | 加载时机与成本 | 适用内容 | 行数预算 |
|---|---|---|---|---|
| `AGENTS.md`（`CLAUDE.md` / `GEMINI.md` 桥接至此） | 无需 frontmatter | 根目录常驻加载（`AGENTS.md` 受 `docGate` 硬限 ≤ 100 行） | 项目总览、40-20-40 路由入口、常用命令、核心文档索引；**绝不堆砌具体编码细则** | ≤ 40–60 行（上限 100 行） |
| `.agents/rules/global-redlines.md` | `trigger: always_on` | **每轮无条件注入**（共享全局 20,000 token 预算，超预算会被降级为指针） | 仅放全仓任意任务都无条件成立的宪法红线与全局通用操作底线（单条 ≤ 2 行） | ≤ 30 行（≤ 10 条） |
| `.agents/rules/<domain>.md` | `trigger: glob`（附 `globs: "..."`） | 仅当触及匹配路径文件时动态加载，未命中 = **0 Token**。`globs` 对**绝对路径与文件名**匹配，含 `/` 的模式**必须**以 `**/` 开头（`docGate` 强检）；**Windows 实测提示**：多模式 `glob` 在部分 Windows 宿主路径下可能未自动注入，启用前须新开会话实测，不稳定则改用 `model_decision` | 经实测可稳定命中且严格绑定单一路径模式的规则 | ≤ 50–60 行 |
| `.agents/rules/<domain>.md` | `trigger: model_decision`（附 `description:`） | 初始仅露 1 行路径+简介，规划期第 0 轮即可见，模型按需读取；未命中 = **0 Token**（Windows 宿主实测 100% 稳定曝光） | **Mio 默认推荐模式**：全部 6 份 L3 领域与测试规则（`rust-core` / `android-ui` / `android-testing` / `desktop-ui` / `ci-and-supply-chain` / `ux-copy-and-strings`）统一使用，description 中写明适用目录与文件形态 | ≤ 50–60 行 |

### Frontmatter 标准写法

```yaml
# L3 全局常驻（always_on，仅 global-redlines.md 使用；建议附 description 防超预算降级后无摘要）
---
trigger: always_on
description: Mio 全仓任意对话无条件成立的宪法红线与全局操作底线。
---

# L3 路径自动触发（glob，仅在宿主实测可稳定命中时使用；单行双引号逗号分隔标量，禁 YAML 数组；含 / 必须以 **/ 开头，纯文件名如 *.proto 例外）
---
trigger: glob
globs: "**/generated/**/*.pb.go, *.proto"
description: 仅在编辑特定生成协议文件时自动生效的示例规则。
---

# L3 语义按需触发（Mio Windows 默认推荐，6 份 L3 领域规则均实测稳定曝光）
---
trigger: model_decision
description: 编写、修改或审查 Mio Rust 后端（core/）代码时必须遵循的架构、安全边界与并发红线。
---
```

## 二、何时建新 Rule 文件 vs 并入现有 Rule

- **并入现有 Rule**：新约束与已有某端规则属于同一触发范围，且并入后该文件仍 ≤ 50–60 行；
- **新建独立 Rule**：触发场景与现有 Rule 正交（例如「写 Android 业务 UI」不需要看「Android 单测 DataStore/Robolectric 坑」，独立为 `android-testing.md` 可让非测试任务 0 Token 负担），或单文件逼近 60 行注意力警戒线；
- **子目录 `AGENTS.md`（运行时事实警告）**：Antigravity 仅从当前打开的工作区根目录**向上回溯**查找根规则，**绝不向下扫描子目录**——从仓库根打开 Mio 时，子目录 `AGENTS.md`（如 `<subdir>/AGENTS.md`）**0 生效**（仅当用户把该子目录单独当工作区打开时才加载）。平时一切端规则统一平铺收口在 `.agents/rules/`（1 层平铺，严禁子目录）。

## 三、高质量规则条文写法

1. **只写静态不变事实（What / Never），不写长步骤（How）**：每条规则必须是可独立判真的约束或平台事实；多步骤排障或编排流程放进 L4 Skill。
2. **禁令三要素**：每条硬禁止必须写清 **禁止什么 + 唯一合规替代 + 对应门禁/测试（若有）**，禁用空洞口号（如“保证代码健壮”）。
3. **零模糊豁免词，零踩坑流水账**：禁止写“一般而言”“除非太小”“上次 X 任务踩过坑所以……”，直接沉淀为无歧义的通用工程条文。
4. **单源声明，供 Skill 指针引用**：规则内给每个小节起清晰短标题，方便 L4 Skill 用 1 行相对链接或路径直接路由过来，杜绝跨文件复制。

## 四、验收自检

- [ ] 确属静态约束而非多步骤流程，且无法直接下沉为 L0 物理卡口
- [ ] `trigger` 选型最小化（能用 `model_decision` / `glob` 的绝不用 `always_on`；`glob` 中含 `/` 的模式全部以 `**/` 开头且为单行逗号标量）
- [ ] 无模糊豁免词，行数与字节均在硬限内（`global-redlines.md` ≤ 30 行，L3 领域规则 ≤ 60 行，`AGENTS.md` ≤ 100 行，`REVIEW.md` ≤ 140 行，单文件 ≤ 24,000 UTF-8 字节）
- [ ] `.agents/rules/` 仅 1 层平铺 `.md` 文件、零相对断链；`CLAUDE.md` 与 `GEMINI.md` 保持桥接至 `AGENTS.md`（`@AGENTS.md` / 符号链接 / 等值同步）
- [ ] 全仓 `.agents/skills/` 中已删除与本条重复的全文复述，改为单行路由指针
- [ ] 实跑 `python tools/check_docs_and_contracts.py --docs; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; python tools/test_doc_gate.py` 退出码 `0`（`docGate` 已全面强校验 `.agents/rules/` 与 `AGENTS.md`）
