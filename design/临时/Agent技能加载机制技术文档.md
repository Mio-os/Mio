# Agent Skill 加载机制技术文档

> 范围：①业界主流 Agent（Anthropic / OpenAI / Google / Cursor / GitHub）如何"发现—编目—加载"skill；②DeepSeek Harness（本人这套框架，checkout 内代码为真源）的 skill 加载实现逐层拆解；③两者对照与取舍。
> 采集时间：2026-10-22。DSH 侧事实全部来自 `D:\DsHerness\resources\app.asar` 内 `@deepseek-ai/dsh-*` 包源码与 README（已解包核对），非推测。

---

## 0. 结论速览（TL;DR）

1. **格式已标准化**：几乎所有实现都吃同一套 [Agent Skills 开放标准](https://agentskills.io/specification)——一个目录 + `SKILL.md`（YAML frontmatter 必填 `name`/`description`）+ 可选 `scripts/`、`references/`、`assets/`。差异不在格式，而在**加载管道**。
2. **加载 = 三级渐进披露**（Progressive Disclosure）：
   - L1 元数据（name+description，约 100 token/skill）→ 启动时进上下文；
   - L2 正文（`SKILL.md` body，建议 <5k token）→ 命中时才进上下文；
   - L3 资源（references/scripts/assets）→ 模型自己按需读/执行，代码本身不进上下文。
3. **"L1 怎么进上下文"是最大分歧点**，三种流派：
   - **系统提示前缀**（Anthropic API/claude.ai、Claude Code 的 listing、Gemini CLI、Cursor 描述）；
   - **持久 user 消息注入**（**DSH 就是这样**，ChatGPT/Codex 的初始 skill list 亦类似）；
   - **无编目、纯命令式**（`/name` 手动调用、`.claude/commands` 式）。
4. **"L2 怎么进上下文"亦分三派**：①模型用通用文件工具自己读（Anthropic 官方叙述：`bash: cat .../SKILL.md`）；②**专用 skill 工具**（DSH 的 `skill(name)`、Claude Code 的 Skill tool、Gemini CLI 的 `activate_skill`）；③宿主在用户 `/name` 时直接把正文注入（DSH 同时支持，Claude Code 也把渲染正文作为一条消息放入会话）。
5. **每层都有预算点**：Claude Code 用「1% 上下文窗口」做 listing 预算、单条 description 封顶 1536 字符；Codex 用「2% 或 8000 字符，可配到 10k token」；DSH 用「每条 description 扇成 500 字符上限」，整表不设总预算但只在 digest 变化时追加。
6. **DSH 的独特之处**：skill 是**注册表服务 + 提供方 + 消费方**三段解耦（`ctx.skills`），支持多来源合并、rank 定序、agent-preset 作用域分层、watcher 热失效、以及**目录摘要 sha256 驱动的"追加式完整替换"**——为此专门让旧目录 token 保持 KV cache 可重用。

---

## 1. 事实标准：Agent Skills 开放标准

来源：[agentskills.io/specification](https://agentskills.io/specification)（Anthropic 2025-12 将其公开为跨平台标准；Claude Code / ChatGPT / Codex / Gemini CLI / Cursor / Copilot 均声明兼容）。

### 1.1 目录结构

```
skill-name/
├── SKILL.md          # 必需：frontmatter + 指令正文
├── scripts/          # 可选：可执行脚本（跑，不进上下文）
├── references/       # 可选：按需读取的文档
├── assets/           # 可选：模板/数据
└── ...
```

### 1.2 frontmatter 字段（标准口径）

| 字段 | 必需 | 约束 |
|---|---|---|
| `name` | 是 | ≤64 字符；`a-z0-9-`；不得首尾/连续连字符；**应与父目录同名** |
| `description` | 是 | 1–1024 字符；必须同时说明「做什么」+「何时用」 |
| `license` | 否 | 许可证名或指向 LICENSE 文件 |
| `compatibility` | 否 | ≤500 字符，声明运行环境要求 |
| `metadata` | 否 | string→string 自由映射 |
| `allowed-tools` | 否 | 空格分隔的预授权工具清单（实验性） |

各产品在此基础上加私有字段（如 Cursor 的 `paths`、Claude Code 的 `when_to_use`/`context: fork`/`paths`/`disallowed-tools`/`model`/`hooks`、DSH 的 `whenToUse`/`disable-model-invocation`/`user-invocable`）。

### 1.3 三级 token 账（标准原文数字）

| 级别 | 何时加载 | 成本 | 内容 |
|---|---|---|---|
| L1 元数据 | 启动即加载（全部 skill） | ~100 token / skill | `name` + `description` |
| L2 指令 | 命中后 | <5000 token 建议 | `SKILL.md` 正文 |
| L3 资源 | 按需 | 未访问为 0 | 引用文件 / 脚本（只回输出） |

社区实践约束：`SKILL.md` 控制在 500 行内，引用链保持一层深（`references/x.md`），避免深层跳转。

---

## 2. 各家 Agent 的加载实现

### 2.1 Anthropic 系（Claude API / claude.ai / Claude Code）

**Claude API & claude.ai**（[overview](https://platform.claude.com/docs/en/agents-and-tools/agent-skills/overview)，[工程博客](https://www.anthropic.com/engineering/equipping-agents-for-the-real-world-with-agent-skills)）

- 分发：`/v1/skills` 上传自定义 skill；预置 `pptx`/`xlsx`/`docx`/`pdf` 以 `skill_id` 引用。
- 运行：必须配合 **code execution tool**；skill 落在容器 VM 的文件系统目录里，**沙箱无网络、不可装包**。
- 加载机制：L1 元数据由宿主**预置进 system prompt**；L2 由模型**用 bash 读文件**（`cat skill/SKILL.md`）拉进上下文；L3 同理按需 `cat`，脚本用 bash 执行、只有输出进上下文。
- 关键论断（博客原文）："Skills 可携带的上下文实际上是**无上限**的"——因为 filesystem + code execution 让未访问内容成本为零。

**Claude Code**（[skills 文档](https://code.claude.com/docs/en/skills)）

- 发现根（优先级 企业 > 个人 > 项目；插件走命名空间）：
  | 位置 | 路径 |
  |---|---|
  | Enterprise | 托管设置目录下 `.claude/skills/<name>/SKILL.md` |
  | Personal | `~/.claude/skills/<name>/SKILL.md` |
  | Project | `.claude/skills/<name>/SKILL.md`（含上溯到 repo root 的每级目录） |
  | Nested | `<subdir>/.claude/skills/...`（首次访问该目录文件时加载） |
  | Additional | `--add-dir` 目录下的 `.claude/skills/` |
  | Plugin | `<plugin>/skills/...`，命令名 `/plugin:skill` |
  | claude.ai 同步 | 下载到 `~/.claude/skills/synced/`，命名空间 `anthropic-skills:` |
- 编目（L1）：把 **skill listing（name + description）注入上下文**；listing 预算 = **模型上下文窗口的 1%**（可 `skillListingBudgetFraction` 调），单条 description + `when_to_use` 合并 **1536 字符**封顶，超预算时优先砍"最少调用"的 skill 的 description，名字始终保留。相关诊断命令：`/doctor`、`/skill-doctor`、`/context`。
- 激活（L2）：Claude 通过 **Skill 工具**加载（`/permissions` 里 deny `Skill` 即可全局禁 skill）；渲染后的 `SKILL.md` **作为一条消息进入会话并跨轮保留**；重复调用同一 skill 且内容未变时只加一行"已加载"，不重复灌正文。
- 生命周期细节：watcher 热生效（`/reload-skills` 兜底）；auto-compaction 后会把最近一次调用过的 skill 的前 5k token 重新挂回，合计预算 25k token。
- 权限：`allowed-tools` 仅在"调用该 skill 的那一轮"授予免询问，下一条用户消息即失效；`disallowed-tools` 反向从池里摘工具（同样一轮）。
- 调用策略：`disable-model-invocation: true` 只允许人 `/name` 调；`user-invocable: false` 只允许模型调；`paths` 按 glob 限定生效范围；`context: fork` 让 skill 在子代理里跑。

### 2.2 OpenAI（ChatGPT + Codex CLI/IDE）

来源：[Build skills](https://learn.chatgpt.com/docs/build-skills)。

- 同一套 `SKILL.md` 目录格式，L1/L2 渐进披露（"ChatGPT and Codex start with each skill's name and description, then load the full SKILL.md instructions when they decide to use that skill"）。
- **Codex 的初始清单还额外带每个 skill 的文件路径**；预算 = **上下文窗口的 2%，未知时 8000 字符**；skill 多时**先截短 description**，再考虑整条省略并给 warning；`skills.max_context_tokens` 可调（上限 10000 token）。
- 发现根（scope 化）：
  | Scope | 路径 |
  |---|---|
  | REPO | `$CWD/.agents/skills`、`$CWD/../.agents/skills`、`$REPO_ROOT/.agents/skills`（**逐级向上扫**） |
  | USER | `$HOME/.agents/skills` |
  | ADMIN | `/etc/codex/skills` |
  | SYSTEM | 随 Codex 打包（skill-creator、plan 等） |
  - 同名 skill **不合并**，选择器里同时出现。
- 激活通道：显式（ChatGPT `@`；Codex CLI/IDE `/skills` 或 `$skill`）+ 隐式（按 description 匹配）。
- 私有元数据 `agents/openai.yaml`：UI 展示（display_name/icon/brand_color/default_prompt）、`policy.allow_implicit_invocation: false`（只允许显式调用）、`dependencies.tools`（声明所需 MCP）。
- 运维：`~/.codex/config.toml` 的 `[[skills.config]] path=... enabled=false` 单条禁用；`$skill-installer` 装社区 skill；跨仓分发走 plugin（plugin = skills + MCP server + 展示资产）。

### 2.3 Google Gemini CLI

来源：[Agent Skills](https://geminicli.com/docs/cli/skills/)、[Creating Agent Skills](https://geminicli.com/docs/cli/creating-skills/)。

- 生命周期明确写成四段：**Discovery → Activation → Consent → Injection → Execution**。
  - Discovery：启动时扫各 tier，把**所有启用 skill 的 name+description 注入 system prompt**。
  - Activation：模型调 **`activate_skill` 工具**。
  - Consent：UI 弹确认框，显示 skill 名、用途、**将要授予访问的目录路径**。
  - Injection：批准后把 `SKILL.md` 正文 + 目录结构加入会话历史，**并把该 skill 目录加入 agent 的允许文件路径**（这才是它能读 `scripts/` 的前提）。
- 发现 tier（低→高优先级）：built-in → extension（扩展包内）→ user（`~/.gemini/skills` 或 `~/.agents/skills`）→ workspace（`.gemini/skills` 或 `.agents/skills`）。同 tier 内 `.agents/skills` 别名优先于 `.gemini/skills`。
- 管理面：`/skills list|link|disable|enable|reload`；CLI `gemini skills list/install/uninstall/link`（`--scope user|workspace`，`--consent` 跳过安全确认）。
- 与 context 文件的分界：`GEMINI.md` = 常驻背景，Skills = **按需专家**。

### 2.4 Cursor

来源：[Skills](https://cursor.com/cn/help/customization/skills)。

- 定位：Skills 比 rules 更"重"——多步流程；rules 常驻上下文，skills **按需 `/name` 或 `@` 附加**。
- 发现根：`.agents/skills/`、`.cursor/skills/`、`~/.agents/skills/`、`~/.cursor/skills/`，**递归遍历**（支持 `skills/shipping/deploy-staging/SKILL.md` 这类分类目录，skill 名取含 `SKILL.md` 的那层目录名）；兼容 Claude/Codex 目录（`.claude/skills`、`.codex/skills` 及用户级）。
- 作用域：monorepo 子目录内的 skill **自动按目录 scope**（仅当 agent 处理该子目录文件时可见），等价于显式 `paths` glob frontmatter。
- 云/远端：只有 `~/.cursor/skills/` 会被同步给 Cloud Agents；`~/.agents/skills/` 不同步。
- 迁移工具：`/create-skill`、`/migrate-to-skills`（把 `alwaysApply:false` 且无 globs 的规则、以及 slash commands 转成 skill）。

### 2.5 GitHub Copilot

来源：[About agent skills](https://docs.github.com/en/copilot/concepts/agents/about-agent-skills)。

- 支持面：Copilot app、Copilot CLI、cloud agent / code review、VS Code / Visual Studio / JetBrains 的 agent mode。
- 发现根：项目级 `.github/skills`、`.claude/skills`、`.agents/skills`；个人级 `~/.copilot/skills`、`~/.agents/skills`（具体可用位置按 surface 而定）。
- 分发：`gh skill` 从 GitHub 仓库安装；社区集合 `github/awesome-copilot`；官方 skills 仓库 `anthropics/skills` 可直接用。

### 2.6 横向对比

| 维度 | Anthropic API/claude.ai | Claude Code | OpenAI ChatGPT/Codex | Gemini CLI | Cursor | Copilot | **DSH（本文第 3 节）** |
|---|---|---|---|---|---|---|---|
| 格式 | SKILL.md 标准 | 标准 + 私有字段 | 标准 + `agents/openai.yaml` | 标准 | 标准 + `paths` | 标准 | 标准子集 + `whenToUse` |
| 发现根 | 上传/预置 | `~/.claude`、`.claude`、插件、同步 | `.agents/skills` 逐级向上 | 4 tier + `.agents` 别名 | `.cursor`/`.agents`（含 claude/codex 兼容） | `.github`/`.claude`/`.agents` | 6 个 root + rank |
| L1 注入口 | system prompt | 上下文 listing | 初始清单（带路径） | system prompt | 描述注入 | （surface 相关） | **持久 user 消息 `<available_skills>`** |
| L2 通道 | 模型 bash 读文件 | Skill 工具（正文跨轮保留） | 读 SKILL.md | `activate_skill` 工具 + 授权目录 | 读 skill 文件 | 读 skill 文件 | **`skill` 工具 + `/name` 手势注入** |
| L1 预算 | 未公开 | 上下文 1%，单条 1536 字符 | 2% / 8000 字符，可配 10k token | 未公开 | 未公开 | 未公开 | **单条 500 字符**，无总量上限 |
| 人工确认 | — | 权限系统 | — | **有 consent 弹窗** | — | — | 无（信任本地内容） |
| 权限授予 | container 能力 | `allowed-tools`（一轮） | `dependencies.tools` 声明 | **目录加入允许路径** | — | — | `resourceBase` 仅"提示" |
| 热更新 | 重新上传 | watcher + `/reload-skills` | 自动检测（必要时重启） | `/skills reload` | 设置同步 | — | **chokidar + fs/observed 同步失效** |
| 调用策略 | — | `disable-model-invocation` / `user-invocable` / `paths` / `context:fork` | `allow_implicit_invocation` | `disable`/`enable` | `paths` | — | `disable-model-invocation` / `user-invocable` |
| 重名裁决 | 覆盖 | 企业>个人>项目；嵌套共存 | **不合并，共存** | tier 高者胜 | 就近作用域 | — | rank → 注册序 → 本地序，先到先得 |

---

## 3. 抽象：所有实现共有的骨架

把上面 6 家压平，是同一台机器：

```
① 发现(discover) ──扫描 root/tier──▶ ② 编目(catalog, L1)
                                        │  进上下文（system prompt / user 消息）
                                        ▼
                         模型判断匹配 ──▶ ③ 激活(activate, L2)
                                        │  工具 / 读文件 / 用户手势
                                        ▼
                                   正文入上下文
                                        │
                                        ▼
                         ④ 资源访问(L3)：读 references、跑 scripts（只回输出）
```

四个必答题（任何实现都要拍板）：

1. **编目放哪**：system prompt（前缀稳定、缓存友好）vs 会话消息（可失效替换、可审计）vs 不编目。
2. **预算怎么切**：总量（1%/2%/无）+ 单条上限（1536/8000/500 字符）+ 超限策略（砍 description 还是砍条目）。
3. **激活是谁的主动权**：模型（工具）、人（`/name`、`@`）、或两者并存（需 `disable-model-invocation` 这类策略位）。
4. **失效怎么传播**：文件改动→编目失效→**能追加替换**还是只能重启；以及替换会不会击穿 KV cache。

---

## 4. DeepSeek Harness 的 skill 加载实现

### 4.1 架构：一个服务 + 两类角色 + 插件装配

DSH 把 skill 能力拆成 **注册表（Service Definition）/ 提供方（Provider）/ 消费方（Consumer）**，全部挂在 Cordis 插件系统上，通过 `ctx.skills` 交互：

```
                ┌─────────────────────────── dsh-skill（注册表 Service "skills"）───────────────────────────┐
提供方(写)       │  SkillRegistry: ScopedLayers(global + preset chain) / collectCache / revision / skills/change │  消费方(读)
────────────────┤                                                                                             ├────────────────
dsh-skill-filesystem(局部 root 扫描+watcher) │                                                             │ dsh-tool-skill（模型目录 + skill 工具 + /name 注入）
dsh-skill-office     (打包 Office 7 件套)   │                                                             │ dsh-client-ui-skill（/ 菜单 + chip + SKILL.md 预览）
dsh-sandbox-windows-acl(打包 ACL 诊断)      │                                                             │ dsh-api-session-controller（skills/list Remote，冷会话可读）
ctx.skills.register()(插件内 runtime skill) │                                                             │ 你自己的代码
                └─────────────────────────────────────────────────────────────────────────────────────────┘
```

挂载顺序（`@deepseek-ai/dsh-base/cordis.patch.yml` L308–315）：

```yaml
- id: skill
  name: '@deepseek-ai/dsh-skill'
- id: skill-filesystem
  name: '@deepseek-ai/dsh-skill-filesystem'
- id: tool-skill
  name: '@deepseek-ai/dsh-tool-skill'
```

三个包都是**可选拼装**：只要注册表不挂就没有 skill 能力；要模型可见必须再挂 `tool-skill`。

### 4.2 数据模型

一个 skill 在三个形态间流转：`Candidate`（发现期摘要）→ `Summary`（编目期，invocation-neutral）→ `Definition`（加载期，含正文）。

```ts
// 发现期（provider.list() 返回）
Candidate {
  name: string            // /^[a-z0-9]+(?:-[a-z0-9]+)*$/ 强校验
  description: string     // 非空，编目时会规范化+截断
  whenToUse?: string
  invocation: { modelInvocable: boolean; userInvocable: boolean }
  source: string          // project-dsh / project-agents / custom / user-dsh / user-agents / bundled / runtime
  provider: string        // filesystem / dsh-office / dsh-windows-acl / runtime ...
  rank: number            // 同名裁决主键
  locator: unknown        // 不透明定位器，原样回传给 provider.get()
  resourceBase?: { kind:'directory';path } | { kind:'url';url } | { kind:'opaque';description }
  path?: string           // 指令文件路径（供 GUI 预览）
  metadata?: Record<string, unknown>
}
// 加载期（provider.get() 返回 = Candidate + content:string）
Definition = { ...summary, content: string }
```

要点：
- **`locator` 与 `metadata` 只在提供方内部使用**，注册表不解释；`path` 会透出给发现消费者（GUI 打开文件预览）。
- 注册表**只做语义验证**（name/description/invocation/source/rank/provider 归属），从不解析正文。
- `rank` 是"来源权威度"，与 token 预算无关。

### 4.3 发现：rank 表与目录约定（`dsh-skill-filesystem`）

每个 lookup 的 `cwd` 先解析"项目根"= **最近含 `.git` 的祖先目录**（找不到就用 cwd），然后按 rank 生成 root 列表：

| Rank | source | 路径 | 备注 |
|---|---|---|---|
| 100 | `project-dsh` | `<projectRoot>/.dsh/skills` | 项目私有 |
| 200 | `project-agents` | `<projectRoot>/.agents/skills` | 跨工具互操作（Codex/Gemini/Cursor 同款） |
| 300 | `custom` | `Config.customSkillDirs` | 显式配置；**preset 可把自己的 `skills/` 塞进来** |
| 400 | `user-dsh` | `<dshHome>/skills`（默认 `~/.dsh/skills`） | 跳过 `.system` 子目录 |
| 500 | `user-agents` | `<agentsHome>/skills`（默认 `~/.agents/skills`） | 兼容共享 agent 配置 |
| 600 | `bundled` | `Config.bundledSkillDir` 或 `$DSH_BUNDLED_SKILL_DIR` | `trustedHost: true`（走 Node fs，绕开沙箱文件服务读打包资源） |

扫描规则（**故意只认一层**）：
- 目录 bundle：`<root>/<name>/SKILL.md`
- 平铺文件：`<root>/<name>.md`
- **不支持** `**/SKILL.md` 嵌套发现；不读 package manifest。

frontmatter 解析（`parseSkillFile`）：
1. 首行必须**恰好** `---`（允许 `\r`），再找下一行 `---` 作为闭合；否则整份文件当正文/被丢弃。
2. YAML 解析失败 → warn 后**整条 skill 丢弃**（不静默放行）。
3. `name`/`description` 缺失或 `name` 不合 kebab-case → warn 丢弃。
4. 调用策略：
   - `disable-model-invocation`（布尔）→ `modelInvocable = !值`
   - `user-invocable`（布尔）→ `userInvocable = 值 !== false`
   - 布尔只接受 YAML bool 与 `true/false/yes/no/on/off/1/0`（大小写不敏感）；**别的一律抛错并丢弃整条 skill**（宁缺勿松）。
   - **拒绝旧键**：写了 `disableModelInvocation`/`modelInvocable`/`userInvocable` 直接报错（`use "disable-model-invocation"`）。
5. `whenToUse`（驼峰，DSH 专有）、`metadata`（map）可选；正文 = 闭合 `---` 之后的文本 `trim()`。
6. 加载（`get()`）**每次重读文件**——正文编辑不需要缓存失效协议，也没有版本号；目录与正文生命周期独立。

### 4.4 注册表：合并、排序、缓存、失效（`dsh-skill`）

**分层**：`ScopedLayers` —— 宿主层（global）+ 每个 agent preset 的层。注册落进"调用方 context 的 scope"层；读取时 `[global, ...chainLayers(viewScope)]` 依次合并，**近层同名直接掩蔽远层**（静默），同层内才比 rank。

**排序与裁决**：

```
compareIndexedCandidates = rank ↑ , providerOrder ↑ (注册先后) , localOrder ↑ (提供方 list() 内顺序)
```

同层内按上述顺序遍历、`seen` 去重 ⇒ **先到先得**，被遮蔽者只留一条 warn 日志（无 API 查询被遮蔽定义）。

**读取接口**：
- `list(options)` / `snapshot(options)` → `Summary[]`（**invocation-neutral**，模型/用户策略由消费方在操作边界各自施加）+ `complete` 标志。
- `get(name, options)` → `Definition | undefined`；非法 name 直接 `undefined` 不抛错。

**缓存**：`collectCache` key = `{cwd, scopes:[scopeId...], revision}`，容量默认 128，FIFO 淘汰；**只缓存目录，从不缓存定义正文**。

**失效**：
- 提供方在自身注册作用域内调 `control.invalidate()` → `revision++`、清缓存、广播 `skills/change`（监听者异常被吞并 warn，不让观察者拖垮加载）。
- 陈旧检测：`get()` 返回的 definition 名 ≠ 选中 candidate 名 ⇒ 判定该提供方目录已过期，`invalidateEntry()`（且仅当产生该 entry 的那次注册仍存活时）清缓存，让下次快照重新发现。
- **没有 TTL**：所有可变来源（远程、DB、插件）必须自己调 `invalidate()`。

**并发与取消**：`waitWithAbort` 让"提供方加载"与"调用方 abort"竞速；`collect` 中途 revision 变化 → 最多重试 2 次，第 2 次仍变则返回结果但**标记不完整且不缓存**（避免把抖动写进缓存）。

**runtime skill**：插件可直接 `ctx.skills.register({name, description, content, ...})` 注入内存 skill（`provider` 默认 `runtime`，rank 250）；同层同名先到先得，重复注册给 no-op disposer。

### 4.5 编目：持久 user 消息 + 摘要驱动的"完整替换"（`dsh-tool-skill`）

编目发生在 **`agent/pre-step`** 钩子（每步、发请求前）：

```
snapshot = ctx.tools.get('skill', agent) === 本插件的 skillTool
             ? await ctx.skills.snapshot({ cwd, scope: agent })
             : { skills: [], complete: true }        // skill 工具被隐藏/被同名遮蔽 ⇒ 视为空
if (!snapshot.complete) return 原决策                      // 不完整观测 ⇒ 不发任何东西（保住 last-good）
skills  = snapshot.skills.filter(isModelInvocable)
entries = skills.map(s => ({ name, description: 规范化+截断(s.description) }))
digest  = sha256(entries.map(e => JSON.stringify([e.name, e.description])).join('\n'))
```

- **摘要（entries）才是事实**，`<system-reminder>` 外壳不参与 digest ⇒ 外壳文案改动不会逼出一次重发。
- 与**会话日志里最近一条可见的 `skill-catalog` 消息**比 digest：
  - 相同 → 不注入（若本步批次里有重复目录消息则剔除）；
  - 不同 → 已发布过则发**完整替换**（"The available skill catalog changed. This complete catalog replaces every earlier available-skills list"），首次则发初始目录；
  - 替换为空 ⇒ 发空 `<available_skills>` 并明确"不得使用旧名字"——**用空表显式销名**，这是"只有追加、不能改写历史"前提下的唯一可行撤回手段。
- 描述规范化：`\s+ → 空格`、`trim`；超 `catalogDescriptionMaxLength`（默认 500，最小 3）截成 `前 N-3 字符 + "..."`。
- 目录形态（初始）：

```markdown
<system-reminder>
A skill is a reusable set of task-specific instructions. The following skills are available in this session:

<available_skills>
- `<name>`: <normalized-and-capped-description>
</available_skills>

If the user names a skill, or the task clearly matches a skill's description, call the `skill` tool with the exact skill name before taking task actions. Load all applicable skills, then follow their full instructions. This catalog contains summaries only; do not infer or follow a skill's instructions until it has been loaded.
A user may also invoke a skill directly; its <skill_content> block then appears in this conversation. Follow it, and do not call the `skill` tool again for that skill.
</system-reminder>
```

最后两句是**防双重加载规则**：目录告诉模型"用户手势注入过的就别再调工具"，与下面的 `/name` 注入配套。

> 为什么用 user 消息而不是 system prompt：system prompt 前缀一变，整条 KV cache 前缀失效；user 消息是**仅追加历史**，旧可重用前缀不受影响，新目录只形成新后缀。

### 4.6 激活：`skill` 工具 + 规范渲染块

工具定义（`defineTool`）：

```ts
name: 'skill'
description: 'Load the full instructions for a skill. Call it before acting on a task that names or clearly matches a skill in the session skill catalog.'
parameters: { name: { type:'string', required:true, description:'The exact skill name from the available skills list.' } }
output.schema: { name, provider, resourceBase?, content }   // 供 UI 冻结切片
```

执行顺序（每一步都可能失败，错误串是契约）：

```ts
if (!isSkillName(args.name)) throw Error(`invalid skill name "<name>"`)
summary = (await ctx.skills.list({cwd, scope:agent})).find(s => s.name === args.name)
if (!summary) throw Error(`skill "<name>" is unknown or no longer available`)
if (!isModelInvocable(summary)) throw Error(`skill "<name>" is not available for model invocation`)
skill = await ctx.skills.get(args.name, lookup)      // 真正加载正文
if (!skill) ... / if (!isModelInvocable(skill)) ...   // 二次校验（防发现-加载之间被改）
```

**一处规范渲染，两条加载路径**（工具结果与 `/name` 注入共用 `renderSkillContent`，来自 `dsh-skill`）：

```markdown
<skill_content name="<escaped-name>">
<skill_resources>
Base directory for this skill: <path>
Resolve relative paths mentioned by this skill against the base directory before using them. Load referenced resources only as needed.
</skill_resources>

<skill_instructions>
<provider-owned-instruction-body>
</skill_instructions>
</skill_content>
```

`resourceBase` 三态提示：`directory`（给基准目录 + 让模型自行 resolve 相对路径）、`url`（基准 URL）、`opaque`（一句话描述）；都没有则"由提供方 `<provider>` 管理"。`name` 走属性转义、provider 文本做 `<>&` 转义，**防止提供方文本伪造框架标签**；正文本身原样嵌入（skill 被视作受信本地内容）。

DSH **不做**"目录→工具→再塞一份注入"的双份：正文只以工具结果形态存在一次，作为普通工具历史保留到压缩为止。

### 4.7 用户侧：`/name` 手势与 GUI

**手势边界**（同一 `agent/pre-step`，先于编目钩子注册，末尾追加）：

```ts
SKILL_GESTURE = /(^|\s)\/([a-z0-9]+(?:-[a-z0-9]+)*)(?=\s|$)/g
```

- 只扫 **`source.kind === 'user'` 的直接用户输入**（任何来源都伪造不了手势），按首次出现去重。
- 命中名字后 `ctx.skills.get(name)`；**未知名字、`userInvocable === false` 一律保持普通行文**（不报错）。
- 命中则以 `user` 角色消息注入**同一份** `<skill_content>`，追加在该步骤所有注入的最后（"背景在前、要处理的东西在最后"）。
- 这同时是 `disable-model-invocation: true` 的**唯一入口**——此类 skill 永不进目录、也永不被 `skill` 工具暴露，只能人工 `/name`。

**GUI 侧**（`dsh-client-ui-skill` + `dsh-api-session-controller`）：
- `/` 菜单候选来自 `skills/list` **Remote**（`ctx.remote.skills`）：只返回 `userInvocable` 的条目，供**未激活的冷会话**读编目（不 Activate Agent）；`modelInvocable:false` 的条目在描述前加"仅限用户"标记。
- 菜单排序是 `rankByName`（大小写不敏感有序子序列、前缀优先）；`skills/list` 失败静默丢掉该菜单组。
- 发出后草稿/消息里的 `/name` 显示为引用 chip；工具行折叠显示 `Skill` + 名字，展开是 `Instructions` 卡片（内容来自**冻结的调用/结果切片**，不读当前目录 ⇒ 回放稳定）；点击已知 skill 打开提供方给出的 `SKILL.md` 路径预览。
- 缓存失效联动：`agent-preset/selected` 丢弃该会话缓存、`plugin-manager/changed` 清全部、`connection/reset` 清全部。

### 4.8 内嵌提供方：打包 skill 怎么进来

两类写法，**都是 `registerProvider`，不是特殊通道**：

1. **`dsh-skill-office`**：`SKILL_NAMES` 7 件套（office / docx / pptx / xlsx / render / recalculate / export-pdf），启动时读 `assets/<name>/SKILL.md` 拿 description 建 Candidate，`rank = BUNDLED_SKILL_RANK (600)`、`source='bundled'`、`resourceBase={kind:'directory', path: <abs>}`；`get()` 时才读正文，并对 render/recalculate/export-pdf **额外追加一段运行时路径说明**（LibreOffice Kit 的 node/cli 绝对路径，来自部署配置 `assetRoot/node/cli`，打包应用禁用时输出 "LibreOffice Kit is disabled in this deployment."）。
2. **`dsh-sandbox-windows-acl`**：注册 `diagnose-windows-sandbox-acl`；因为资源要被 shell 真执行，它把 `SKILL.md` + `scripts/*.ps1` **拷到 `mkdtemp` 私有目录**（ASAR/SEA 内文件不可直接给外部 PowerShell），`resourceBase` 指向该临时目录，fiber dispose 时 `rm -rf`。

> 这两条合起来解释了：**"打包 skill" 与 "磁盘 skill" 在注册表眼里完全等价**——rank 600 与其它来源一视同仁地参与合并，只是来源更权威。

### 4.9 本会话实测（可复现校验）

- 本会话 system-reminder 里的 8 条 = `office` 7 条（`dsh-skill-office`，桌面组合挂载，assetRoot 指向 `resources/runtime/office-skills`）+ `diagnose-windows-sandbox-acl` 1 条（`dsh-sandbox-windows-acl`）。
- `~/.dsh/skills` 与工作区 `D:\Mine\MineChat\.dsh/skills`、`.agents/skills` **都不存在** ⇒ `dsh-skill-filesystem` 的 100–500 号 root 全空，一条磁盘 skill 也没有。这验证了"空 root 是合法空状态，不产生诊断噪声"。

### 4.10 DSH 与业界的关键差异与取舍

| 决策点 | 业界常见 | DSH 选择 | 代价 / 收益 |
|---|---|---|---|
| L1 注入口 | system prompt 前缀 | **持久 user 消息** | 收益：只追加，KV cache 前缀不失效；代价：目录不在"系统级"，模型对它的服从度需要目录内指引补强 |
| 编目更新 | 重启/刷新 | **digest 驱动的追加式完整替换 + 空表销名** | 收益：会话内热生效、可审计；代价：每次变更追加全量（token ∝ 目录大小），且要专门处理"旧名字" |
| 激活 | 读文件 / 单一工具 | **专用 `skill` 工具**（与 `/name` 共用渲染） | 收益：输出可冻结、UI 可渲染、错误语义明确；代价：多一个工具 schema 的固定 token 与缓存前缀位 |
| 来源 | 单目录或固定 tier | **注册表 + rank + scope 分层** | 收益：多来源/多 preset/插件运行时注入统一；代价：合并语义复杂（掩蔽静默、无遮蔽查询 API） |
| 信任 | 部分产品要 consent | **不询问，本地内容视为可信** + 输出转义 | 收益：不打断流程；代价：安全边界靠"只装可信 skill"约定 |
| 资源 | 常给附件/自动读 | **只给 `resourceBase` 提示**，读不读由模型决定 | 收益：零无谓读；代价：模型可能不读（文档明列为已知限制） |
| 预算 | 总量预算 + 砍描述 | **只卡单条 500 字符** | 收益：实现简单、行为可预测；代价：skill 极多时目录可能膨胀（无总量闸） |

### 4.11 已知限制（取自各包 README，非推测）

- **失效由提供方驱动**：注册表无 TTL，一个慢提供方会拖慢其后所有提供方；不响取消的提供方无法被杀。
- **不保留不完整观测**：被拒提供方直接省略，异常 I/O 会让观测标 incomplete（消费方保 last-good），但注册表不存"最后一份可用目录"。
- **重名先到先得**：无 API 枚举被遮蔽定义；近层静默掩蔽远层。
- **发现深度一层**：`<root>/<name>/SKILL.md` 与 `<root>/<name>.md`，嵌套树与包 manifest 不认。
- **正文无版本协议**：正文改动不影响目录 digest，也不通知模型；旧工具结果仍是历史事实。
- **正文无大小上限**：提供方可返回撑爆下一步上下文的正文（只有目录描述被截断）。
- **资源是指引不是附件**：工具不列举、不代取引用文件。
- **目录替换全量**：一个名字/描述变化即追加全部可见摘要（token ∝ 目录规模）。

---

## 5. 若要给 MineChat 落地（映射建议）

MineChat 是 Kotlin/Compose 客户端（`app → feature/* → core:domain → core:model`），若要把这套机制接进来，按 DSH 的三段式最小可行切分如下（只列映射，不含实施）：

| DSH 概念 | MineChat 对应位置 | 说明 |
|---|---|---|
| `ctx.skills` 注册表 | `core:domain` 里新增接口（如 `SkillRegistry`）+ `core:repository` 实现 | 纯 Kotlin 接口，不碰 Context/Room |
| 提供方 `list()/get()` | `core:domain` 端口，实现分别为「内置 assets」「导入目录」「RAG 知识库」 | 与 DSH 同形：候选只带摘要，正文按需读 |
| 根目录/rank | 应用私有目录 + 导入目录（2 档即可） | 移动端没必要 6 档；沙箱路径单一 |
| L1 编目 | **提示词管线的一个注入段** | 注意 MineChat 铁律：ST 四件套以外不得隐式注入 prompt 管线（见 `design/claude/st-boundary.md`）——skill 目录若进管线，必须作为**显式原生能力**走自有通道，且不与预设/世界书/正则语义纠缠 |
| L2 激活 | 显式工具调用（与 `workenv_*`、`search_knowledge` 同款"唯一暴露面"模式） | 符合"零隐式注入"纪律 |
| 目录热更新 | 文件观察（可选）或手动刷新 | 移动端可先不做 watcher |
| `/name` 手势 | 输入框前缀解析 → 该轮注入 | 与 DSH 一样保留"仅人工"档（`disable-model-invocation`） |

---

## 6. 附录：源码地图与来源

### 6.1 DSH 侧（解包后路径以 `@deepseek-ai/` 包名标注）

| 关注点 | 包 | 文件 |
|---|---|---|
| 注册表/合并/缓存/渲染块 | `dsh-skill` | `lib/index.js`（`SkillRegistry`、`renderSkillContent`、rank 常量 250/600） |
| 本地发现/frontmatter/watcher | `dsh-skill-filesystem` | `lib/index.js`（root rank 100–500、`parseSkillFile`、`SkillWatchManager`） |
| 编目消息/`skill` 工具/`/name` 注入 | `dsh-tool-skill` | `lib/index.js`（`agent/pre-step` ×2、`SKILL_GESTURE`、`digestCatalogEntries`） |
| 打包 Office 提供方 | `dsh-skill-office` | `lib/index.js`（7 件套 + LibreOffice 运行时注入） |
| 打包 ACL 诊断提供方 | `dsh-sandbox-windows-acl` | `lib/types-*.js`（`registerAclDiagnosisSkill`，临时目录拷贝） |
| 模型/用户可见性 Remote | `dsh-api-session-controller` | `lib/types/skill-catalog.js`（`ctx.remote.skills.list`，冷会话可读） |
| GUI 引用/工具行 | `dsh-client-ui-skill` | `lib/client.js` |
| 装配清单 | `dsh-base` | `cordis.patch.yml` L308–315 |
| agent-preset 侧 skill 根 | `dsh-web-app` | `presets/cordis.patch.yml` L122–128（`customSkillDirs` 指向 `dsh-agent-preset/skills`） |

### 6.2 业界来源

- Agent Skills 规范：<https://agentskills.io/specification>
- Anthropic 工程博客：<https://www.anthropic.com/engineering/equipping-agents-for-the-real-world-with-agent-skills>
- Anthropic Agent Skills 总览：<https://platform.claude.com/docs/en/agents-and-tools/agent-skills/overview>
- Claude Code Skills：<https://code.claude.com/docs/en/skills>
- OpenAI「Build skills」（ChatGPT + Codex）：<https://learn.chatgpt.com/docs/build-skills>
- Gemini CLI Agent Skills：<https://geminicli.com/docs/cli/skills/>、<https://geminicli.com/docs/cli/creating-skills/>
- Cursor Skills：<https://cursor.com/cn/help/customization/skills>
- GitHub Copilot Agent Skills：<https://docs.github.com/en/copilot/concepts/agents/about-agent-skills>

> 注：本文件的 DSH 部分为对 `app.asar` 内已发布 JS 与随包 README 的源码级核对；业界部分为官方文档口径，产品迭代较快（尤其预算数值与目录清单），引用时请以对应链接的当前版本为准。
