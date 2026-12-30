# Git 变基、回移植（Backport）与规范化 PR 创建完整手册

> 本手册完整整合浅克隆渐进变基、堆叠依赖 PR 重叠、精确 SHA 租约安全推送、历史维护分支回移植（Backport）以及零转义规范化 Pull Request 创建的端到端工程流程，并适配 Mio 仓库的 Windows PowerShell 5.1 环境与安全红线。

## 目录

- [一、变基同步与堆叠 PR 重叠（Rebase PR）](#一变基同步与堆叠-pr-重叠rebase-pr)
  - [1.1 变基前核查](#11-变基前核查)
  - [1.2 执行变基](#12-执行变基)
  - [1.3 变基后验证](#13-变基后验证)
  - [1.4 精确 SHA 租约安全推送](#14-精确-sha-租约安全推送)
  - [1.5 堆叠依赖 PR 重叠（Restack）](#15-堆叠依赖-pr-重叠restack)
  - [1.6 `gh stack` 实战行为与注意事项](#16-gh-stack-实战行为与注意事项)
- [二、历史维护分支回移植（Backport PR）](#二历史维护分支回移植backport-pr)
  - [2.1 输入参数与前置确认](#21-输入参数与前置确认)
  - [2.2 回移植七步完整流程](#22-回移植七步完整流程)
  - [2.3 回移植 PR 标题与正文规范](#23-回移植-pr-标题与正文规范)
- [三、规范化 Pull Request 创建流程（PR Creator）](#三规范化-pull-request-创建流程pr-creator)
  - [3.1 标准八步创建流程](#31-标准八步创建流程)
  - [3.2 四大核心原则](#32-四大核心原则)

---

## 一、变基同步与堆叠 PR 重叠（Rebase PR）

当需要将单个 PR 或一组堆叠依赖 PR 移动到更新的主干基线（如 Mio 的 `main`，或长期发布维护分支），或者 PR 与基线冲突、变基后 CI 失败、需要重叠下层变更影响的上层分支时，按本节执行。

**基本原则**：
- 优先使用 **rebase（变基）** 而非 merge（合并提交），保持提交历史线性清晰。
- 全程保持原 PR 的 **draft（草稿）状态不变**，不要擅自把草稿转为 Ready for Review，也不要擅自退回草稿。
- 涉及覆盖远端历史分支的强推操作，在 Mio 中必须事先获得用户显式授权。

### 1.1 变基前核查

1. **核查当前工作区状态**：严禁在包含无关本地改动的工作树上直接执行变基。先检查 `git status --short` 并遵守脏工作树共生原则，不触碰、不覆盖非本任务文件。
2. **使用显式强制 refspec 拉取目标基线**：
   ```powershell
   git fetch origin +refs/heads/<base-branch>:refs/remotes/origin/<base-branch>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```
   （例如 `<base-branch>` 为 `main` 时，拉取 `+refs/heads/main:refs/remotes/origin/main`。）
3. **浅克隆（Shallow Clone）渐进加深以定位共同祖先（`merge-base`）**：
   如果仓库是浅克隆导致当前历史不足以找到共同祖先，必须分段加深拉取，直至 `git merge-base` 成功返回有效提交哈希：
   ```powershell
   git fetch --deepen=200 origin +refs/heads/<base-branch>:refs/remotes/origin/<base-branch>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   git merge-base HEAD origin/<base-branch>
   ```
   > **硬警示**：在找不到 `merge-base` 的情况下强行变基，Git 会把大量无关历史重放一遍并报出铺天盖地的 `add/add` 冲突。遇到此类现象**必须立刻 `git rebase --abort` 并继续 `--deepen`**，绝不要硬着头皮手工解这些虚假冲突。
4. **检查目标基线自身的 CI 健康度**：先确认目标基线提交本身的 CI 是否为绿灯。如果主干基线在相同业务区域本身就已经爆红，应等待基线修复后再变基，不要推送一个注定失败的变基结果。
5. **审阅基线在 PR 影响路径上的新提交**：
   ```powershell
   git log <old-base>..origin/<base-branch> -- <paths>
   ```
   如果基线中已经合入了等价修复或功能改动，**立刻停下并与 PR 负责人/用户讨论缩减或调整本 PR 范围**，避免重复改动或误覆盖新逻辑。

### 1.2 执行变基

- 执行标准变基：`git rebase origin/<base-branch>`；当已知精确旧基线提交（或需要剥离旧父分支提交）时，使用 `git rebase --onto origin/<base-branch> <old-base>`。
- **先列全量冲突再分类处置**：
  ```powershell
  git diff --name-only --diff-filter=U
  ```
  务必先拿到完整冲突清单，防止自动生成文件或锁文件在截断输出中遮蔽真正的源码冲突。
- **双向意图保真**：解决冲突时必须同时保留基线与当前 PR 的双方真实意图；若本 PR 删除或重命名了某些 API / 契约字段，必须在最新基线代码树中全仓搜索是否出现了新增调用方。
- **谨慎对待 Squash 风格变基**：压缩合并式变基会彻底改写 PR 的提交历史，**仅在获得 PR 负责人明确批准、且预先基于旧 `HEAD` 创建备份分支后**才允许执行。
- **推送前复查基线是否移动**：准备推送前立即再次 `git fetch` 基线。若基线在你解冲突期间又向前推进了，询问 PR 负责人是否需要重做一次变基——通常无需重复变基，盲目自动循环追赶高频主干极易陷入死循环。

### 1.3 变基后验证

**一次“无文本冲突”的干净变基依然可能让 CI 爆红**，变基完成后必须执行实质验证：

- **运行受影响端的静态检查与类型校验**：基线在旧分支切出之后可能新增了 lint、Clippy、门禁或 TypeScript 严格规则，它们会直接命中旧 PR 代码。按 Mio 波及端运行对应门禁：
  - 全仓文档与契约：`python tools/check_docs_and_contracts.py`
  - Rust 核心：`cd core; cargo clippy --workspace --all-targets -- -D warnings`
  - Desktop / Web：`cd desktop; pnpm.cmd check`
  - Android：`cd android; .\gradlew.bat :app:compileDebugKotlin lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate --console=plain`
- **完整编译所有受影响的 Rust / Kotlin / TypeScript 调用点**，不要只凭肉眼判断签名兼容。
- **运行基线自旧基线以来新增的测试与快照套件**：对涉及契约、Schema 或渲染快照的模块，运行**完整的相关黄金快照/测试套件**，而不仅仅只跑当前 PR 新增的局部夹具。
- **依赖与锁文件卫生**：只要 `package.json` 发生变动，必须同步更新 `pnpm-lock.yaml` 并执行 `pnpm.cmd install --frozen-lockfile` 验证（注意：`--lockfile-only` 不会真正填充 `node_modules`）；同时回退锁文件中与本 PR 无关的漂移改写。
- **严禁误提交无关原生构建产物**：因本地重编原生库（如 `.so`、桌面打包产物）而顺带生成的非本任务构建输出，绝不能混入本次提交。
- **变基后 CI 失败先对比基线**：若推送后远端 CI 仍失败，先将报错与目标基线提交的 CI 结果逐项比对，确认是主干既有抖动还是变基引入，再决定是否改代码。

### 1.4 精确 SHA 租约安全推送

- **将 `--force-with-lease` 精确钉死到你刚刚核查过的远端提交 SHA**（绝不使用裸 `--force`，也不依赖未指定 SHA 的宽泛租约）：
  ```powershell
  git push --force-with-lease=refs/heads/<branch>:<old-remote-sha> origin <branch>
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
  ```
- **远端已移动立刻停手**：如果上述命令因租约不匹配而拒绝推送，说明远端分支已有新提交。立刻停止并 `git fetch` 检视差异，**严禁未经询问覆盖他人提交**。
- **推送后终态核验**：推送完成后，核查对应 PR 的最新 `head` SHA、`base` 分支、draft 状态以及 GitHub 可合并性（mergeability）。

### 1.5 堆叠依赖 PR 重叠（Restack）

当多个 PR 形成上下游依赖栈、且下层分支发生修改或变基时：

- **使用 `gh stack` 自动重叠**：如果该栈由 `gh stack` 管理，可执行 `gh stack rebase --upstack`（或 `gh stack sync`）逐层向上推进。**即使自动工具执行成功，完成后仍必须逐层执行下方第 4、5、7 步核验**。
- **手工自底向上逐支重叠并逐支推送**（未启用 `gh stack` 或自动重叠失败时）：
  1. **改动归位**：把每一处代码修改提交到真正拥有该逻辑的那一层分支上（归属不清时，用 `git log` 或 `git blame` 追溯提交历史判定归属）。
  2. **先推下层再拉精确尖端**：推送下层父分支后，立刻 `git fetch` 获取其精确的远端 tip SHA。
  3. **用 `--onto` 精确迁移子分支**：
     ```powershell
     git rebase --onto <new-parent-tip> <old-parent-tip> <child>
     if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
     ```
  4. **用 `git range-diff` 核验补丁保真**：
     ```powershell
     git range-diff <old-parent-tip>..<old-child-tip> <new-parent-tip>..<new-child-tip>
     ```
     逐条确认子分支自身的逻辑改动未在解冲突过程中被意外吞掉或扭曲。
  5. **逐层跑格式化、Lint 与聚焦检查**：中间层的任何编译或门禁失误都会连锁拖垮上方所有依赖层，必须在每一层当场验证通过。
  6. **按精确 SHA 租约推送子分支**，然后沿栈向上对下一层重复第 2–6 步。
  7. **核验远端祖先关系与可合并性**：对每一对相邻远端头部执行祖先关系检查，确认堆叠链条未断裂，并检查每个 PR 的可合并性：
     ```powershell
     git merge-base --is-ancestor origin/<parent> origin/<child>
     if ($LASTEXITCODE -ne 0) { Write-Error "祖先关系校验失败：parent 不是 child 的祖先" }
     ```

### 1.6 `gh stack` 实战行为与注意事项

在基于 GitHub 的堆叠 PR 工作流中使用 `gh stack` 时，须留意以下实际行为边界：

- `gh stack link` 需要对仓库 PR 与 stack 的读权限（因为它会先拉取现有 stack 列表）。链接动作本身是可选的——只要一个 PR 的 `base` 分支指向其父分支，GitHub 就已经能够正确展示堆叠 diff。
- `gh stack link` 会将指定 PR 追加到已有 stack 的顶部。
- GitHub 有时会拒绝修改已经归属于某个 stack 的 PR 的 `base` 字段；如果只是更新 PR 正文描述，请求参数中应省略 `base`。
- `gh stack submit --auto` 有时会发出“无法创建 GitHub stack”的警告，但实际上已经创建了对应的依赖 PR；遇到警告后务必逐一检查每个 PR 的 `base` 分支与 draft 状态。
- `gh stack view --json` 的缓存视图可能滞后于真实 Git 引用，关键判断务必以本地拉取后的 `git rev-parse` 与 `git merge-base` 为唯一真相。
- 堆叠 PR 的 CI Gate（门禁流水线）在前序父 PR 处于红灯状态时，可能会主动跳过后续子 PR 的测试执行；排查子 PR 状态时须结合前序 PR 的 CI 结果一并定位。

---

## 二、历史维护分支回移植（Backport PR）

当需要将一个已经合入主干（如 `main`）的 PR 修复或特性回移植（cherry-pick）到旧版本维护/发布分支（如活跃维护分支 `releases/lts/active`、旧维护分支 `releases/lts/maintenance` 或指定 `release/<x.y>` 分支）时，按本节执行。

### 2.1 输入参数与前置确认

- **必需输入**：源 PR 编号（`<pr-number>`）与目标发布/维护分支名（`<target-branch>`）。常规目标为团队指定的活跃/历史维护分支；仅在极罕见情况下（某个不受现有维护线覆盖的旧次版本紧急修复），才会由维护者从该版本最后一个 tag 切出独立旧次版本分支作为目标。
- **目标分支不明必须先问**：如果用户未给出目标分支且无法从上下文确信推断，**在修改任何 Git 状态之前先向用户确认**（常规优先建议当前活跃维护分支，除非用户明确点名旧次版本线）。
- **禁止硬编码目标分支**：始终把 `<target-branch>` 作为参数变量处理，除非用户显式指定具体分支名，绝不写死。

### 2.2 回移植七步完整流程

1. **切换分支前核查工作区状态**：
   ```powershell
   git status --short
   git branch --show-current
   ```
   完整保留无关的本地未提交改动。未经用户明确同意，严禁覆盖、执行 `git reset` 或擅自 `git stash`。

2. **同步源主干与目标发布分支**：
   ```powershell
   git fetch origin <source-branch>:refs/remotes/origin/<source-branch> <target-branch>:refs/remotes/origin/<target-branch>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```
   （在 Mio 仓库中 `<source-branch>` 通常为 `main`。）

3. **精准定位源分支上落地的合入提交**：
   ```powershell
   gh pr view <pr-number> --json number,title,state,url,mergeCommit,baseRefName,headRefName
   git log origin/<source-branch> --oneline --fixed-strings --grep="(#<pr-number>)"
   ```
   - 当 PR 状态为 `MERGED` 且 `mergeCommit.oid` 确实包含在 `origin/<source-branch>` 历史中时，**优先采用 `mergeCommit.oid`**。
   - 若 GitHub 接口未返回可用的合并提交，再使用 `git log --grep` 检索结果，并逐一核对提交主题确实引用了目标 PR 编号。

4. **从目标发布分支切出回移植分支**：
   ```powershell
   git switch -c backport-<pr-number>-to-<target-branch> origin/<target-branch>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```
   **按需构建判定（避免无效全量编译）**：
   - 仅准备 cherry-pick 提交或开启 PR、未涉及原生运行测试时，跳过全量重编；
   - 仅改动前端 TypeScript / Kotlin / 文档脚本时，只跑对应端构建与测试；
   - 仅当回移植触及 `core/` Rust 核心且需要真宿主联调或原生集成测试时，才按 Mio 原生重编判定执行 16KB `.so` 或桌面便携包构建。

5. **带来源追溯地执行 Cherry-Pick**：
   ```powershell
   git cherry-pick -x <merged-commit-sha>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```
   - 使用 `-x` 在提交信息中自动记录 `(cherry picked from commit <sha>)` 溯源标记。
   - **冲突解决原则**：优先维护目标发布分支既有 API 与行为的**向后兼容性约束**，不可将主干的破坏性变更带入维护线。
   - **空提交排查**：若 cherry-pick 提示结果为空，先核实该修复是否已经存在于目标发布分支中；若已存在，直接向用户汇报，避免开启重复 PR。

6. **执行覆盖触及文件的最窄精准验证**：
   优先运行直击触及文件的聚焦单元测试、受影响端类型校验（如 `desktop/` 的 `pnpm.cmd typecheck`、Rust `cargo test -p <crate>`、Android 定向 `:testDebugUnitTest --rerun`），若涉及行为变更则补跑对应集成测试与契约门禁 `python tools/check_docs_and_contracts.py`。

7. **开启回移植 PR**：
   按照下方第三节的规范化 PR 流程推送分支并创建 PR，但注意两项覆盖项：
   - 显式指定目标基线为 `--base <target-branch>`，绝不沿用默认主干分支；
   - 除非用户明确要求直接开放审阅，回移植 PR **默认以 `--draft` 草稿状态创建**。

### 2.3 回移植 PR 标题与正文规范

回移植 PR 的标题应清晰标示目标维护线与原 PR 标题：

```text
[<target-branch-label>] <original PR title>
```

示例：
```text
[lts-active] fix(core): prevent symlink escape during patch apply
```
或：
```text
[lts-maintenance] fix(desktop): discard stale workspace response on switch
```

正文保持简洁明确、直指来源 PR 与目标分支：

```markdown
Backports #<original-pr-number> (<original PR title/link>) to `<target-branch>`.
```

---

## 三、规范化 Pull Request 创建流程（PR Creator）

本节定义创建高质量、合乎仓库规范与安全护栏的 Pull Request 的端到端步骤。

### 3.1 标准八步创建流程

1. **分支管理（最高优先级安全护栏）**：
   **严禁直接在 `main` 分支上开发或提交**。先确认当前分支名：
   ```powershell
   git branch --show-current
   ```
   若输出为 `main`（或仓库默认受保护主干分支），**必须**立刻切出语义清晰的特性/修复分支：
   ```powershell
   git checkout -b <new-branch-name>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```

2. **核查并原子化提交改动**：
   运行 `git status --short` 核查未暂存与未提交文件。确保所有预期改动均已提交且不夹带任何无关脏文件或敏感文件（`keystore/`、`local.properties`、`.env*` 等）。**严禁直交 `main`**。
   在 Mio 的脏工作树共生与多轨并行环境下，严禁使用裸 `git add .` / `git add -A`，必须按显式路径清单原子提交：
   ```powershell
   # 若包含新文件，先按显式路径注册意图
   git add -N -- <new-file-1> <new-file-2>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   # 仅提交本任务显式文件清单
   git commit --only -m "type(scope): description" -- <file-1> <file-2>
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```

3. **定位仓库 PR 模板**：
   检索仓库中的 Pull Request 模板文件：
   - 优先检查 `.github/PULL_REQUEST_TEMPLATE.md`（部分仓库亦可能使用小写文件名或专门的模板子目录）；
   - 如果仓库提供多个分类模板（例如缺陷修复模板 vs 新功能模板），结合本次变更性质选用最匹配的一份，或先询问用户确认。

4. **通读模板全文**：
   完整阅读所选 PR 模板的每一段要求、标题结构与检查项，切忌凭记忆套模板。

5. **严格遵循模板起草 PR 描述**：
   - **标题结构（Headings）**：完整保留模板中的所有章节标题，不擅自删节。
   - **勾选框诚实核对（Checklists）**：逐项对照真实执行记录。只有**确已完成并有实跑证据**的项才标 `[x]`；不适用或未执行的项保持 `[ ]` 以维持审计透明（仅在模板明确允许省略时才可移除，默认保留未勾选并注明原因）。
   - **变更内容（Content）**：用清晰精炼的语言概括改动背景、核心方案与影响范围。
   - **关联 Issue（Related Issues）**：准确关联所修复或相关的 Issue 编号（例如 `Fixes #123`）。

6. **提交前全量预检（Preflight Check）**：
   在推送和创建 PR 之前，必须按受波及端跑完 Mio 交付终验门（对应常规项目的预检脚本），确保构建、Lint、契约与单测全部绿灯：
   ```powershell
   python tools/check_docs_and_contracts.py
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```
   并补跑受波及端的 Rust（`cargo test --workspace` + `cargo clippy --workspace --all-targets -- -D warnings`）、Android（Gradle 门禁 + 单元测试 `--rerun`）、Desktop（`pnpm.cmd check` + `pnpm.cmd build`）或 Website（`pnpm.cmd test` + `pnpm.cmd build`）。**任一门禁失败必须先修绿，绝不带红建 PR**。

7. **安全推送分支（最高优先级安全护栏）**：
   推送前再次核对当前分支名**绝不是 `main`**，随后执行非交互式推送：
   ```powershell
   $branch = (git branch --show-current).Trim()
   if ($LASTEXITCODE -ne 0 -or -not $branch -or $branch -eq "main" -or $branch -eq "master") {
       throw "安全阻断：禁止推送受保护主干分支 ($branch)"
   }
   git push -u origin HEAD
   if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
   ```

8. **使用 `gh` CLI 配合 `--body-file` 零转义创建 PR**：
   为避免多行 Markdown、代码块反引号和引号在 PowerShell 5.1 命令行中被转义损坏，**必须先将起草好的 PR 正文写入临时文件，再通过 `--body-file` 传入，创建成功后清理临时文件**：
   ```powershell
   $tmpBody = Join-Path $env:TEMP ("mio-pr-body-" + [guid]::NewGuid().ToString("N") + ".md")
   # 1. 将完整 PR 描述写入 $tmpBody（UTF-8 无 BOM）
   # 2. 使用 --body-file 创建 PR（按需附加 --base <target-branch> 或 --draft）
   gh pr create --title "type(scope): succinct description" --body-file $tmpBody
   $rc = $LASTEXITCODE
   # 3. 清理临时文件
   if (Test-Path $tmpBody) { Remove-Item -Force $tmpBody }
   if ($rc -ne 0) { exit $rc }
   ```
   - **标题格式（Title）**：严格遵循 [Conventional Commits](https://www.conventionalcommits.org/) 规范（例如 `feat(desktop): add provider quick filter`、`fix(core): guard dangling symlink on patch`）。

### 3.2 四大核心原则

- **安全第一（Safety First）**：绝不向 `main` 直接提交或推送，这是凌驾于一切效率之上的最高优先级护栏。
- **模板合规（Compliance）**：绝不忽略或敷衍仓库 PR 模板；模板里的每一段都是为了减少审阅返工而设。
- **内容完整（Completeness）**：完整填写所有相关章节，给出可复现的验证命令与结果。
- **绝对诚实（Accuracy）**：绝不为自己没有真正跑过或没有完成的检查项打勾 `[x]`。
