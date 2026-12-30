# 分支收尾执行命令手册（Windows PowerShell 5.1）

仅在用户明确拍板对应选项后执行，全程严禁 `--no-verify` 或未经授权的 `--force`。

## 选项 1：本地合并回 `<base-branch>`
```powershell
git checkout <base-branch>; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; git merge <feature-branch>
```
合并完成后，**必须在合并结果上重新执行 `check-verify` 关键验证**；若失败立即停下保留现场排查，绝不删除原特性分支。全绿后再安全清理：
```powershell
git branch -d <feature-branch>
```

## 选项 2：推送到远端并建 PR（零转义与双锁防误推 `main`）
- **双锁保护**：推送前先校验当前分支名非 `main`/`master` 且已获用户确认。
```powershell
git push -u origin <feature-branch>
# 使用 --body-file 防止 PowerShell/反引号转义损坏，PR 勾选框须诚实反映真实运行状态
gh pr create --base <base-branch> --title "<title>" --body-file "<path-to-pr-body.md>"
```
若被远端拒绝，先排查远端最新提交（严禁擅自 `--force`）。

## 变基同步、精确 SHA 租约强推、回移植与堆叠 PR
- **浅克隆渐进变基**：若历史不足导致找不到 `merge-base`，逐段加深 `git fetch --deepen=50 origin <base-branch>` 直至露出共同祖先后再 `git rebase origin/<base-branch>`。
- **变基后双验证**：先用 `git range-diff <old-base>..<old-head> <new-base>..<new-head>` 核对仅产生预期冲突解决，且**仅在用户明确授权覆盖远端特性分支时**使用精确 SHA 租约强推：
  ```powershell
  git push --force-with-lease=refs/heads/<feature-branch>:<expected-remote-sha> origin <feature-branch>
  ```
- **历史分支回移植（Backport）**：从目标维护分支拉出新分支执行 `git cherry-pick -x <sha>`，冲突解决后重走验证并用独立 PR 提交。
- **堆叠 PR（Stacked PRs）与隔离 Worktree**：操作堆叠分支工具（如 `gh-stack`）须全程非交互并核查每次命令退出码为 `0`；使用 `git worktree` 完成任务退出时**保留 worktree 现场不擅自删除**（待用户确认清理）。

## 选项 3：暂不集成
保留当前分支不动，向用户如实汇报分支名与最新 `git rev-parse --short HEAD`。

## 仅当用户主动明确要求丢弃时
先完整列出将被永久删除的分支名与提交列表，要求用户输入精确词 `discard` 二次确认后再执行：
```powershell
git branch -D <feature-branch>
```
