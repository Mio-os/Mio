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

## 选项 2：推送到远端并建 PR
```powershell
git push -u origin <feature-branch>
```
若被远端拒绝，先排查远端最新提交（严禁擅自 `--force`）；推送成功后通过 `gh` CLI（若已配置）或提供链接协助创建 PR。

## 选项 3：暂不集成
保留当前分支不动，向用户如实汇报分支名与最新 `git rev-parse --short HEAD`。

## 仅当用户主动明确要求丢弃时
先完整列出将被永久删除的分支名与提交列表，要求用户输入精确词 `discard` 二次确认后再执行：
```powershell
git branch -D <feature-branch>
```
