---
trigger: model_decision
description: 编写、修改或审查 GitHub Actions 工作流（.github/workflows/*）、打包发版脚本（**/scripts/*）、门禁工具（tools/*）、依赖锁文件或不可信外部 PR 检出流程时必须遵循的 CI 与供应链安全红线。
---

# Mio CI 与供应链安全红线

## GitHub Actions 最小权限与防注入
- **顶层零权限声明**：工作流顶层固定设置 `permissions: {}`，仅在具体 `job` 按需授予最小权限（如 `contents: read`），禁止默认继承宽权限 `GITHUB_TOKEN`。
- **防命令注入（Zero Inline `${{ }}`）**：严禁在 `run:` shell 脚本内直接插值 `${{ github.event.* }}`、`head_ref`、PR 标题/正文或提交信息；所有外部上下文必须先绑定到 `env:` 环境变量，再在脚本中带双引号安全引用。
- **凭证不落盘与 40 位 SHA 钉死**：`actions/checkout` 显式配置 `persist-credentials: false`（除确需推送标签的独立发版作业）；所有第三方 Action 必须钉死至 40 位完整 Commit SHA 并附版本注释（如 `@<40-sha> # v4.2.2`），禁止裸浮标 `@main` / `@v4`。
- **不可信外部 PR 隔离**：处理 `pull_request_target` 时严禁在特权上下文中检出并执行外部 PR 代码、脚本或 `Makefile`/`package.json` 钩子。

## 依赖锁文件、Python 哈希与门禁脚本安全
- **锁定确定性安装**：Node/pnpm 使用 `--frozen-lockfile`，Rust 校验 `Cargo.lock`，Gradle 保持依赖版本声明清晰；CI 安装关键 Python 门禁依赖时优先使用带校验和的锁定清单（`pip-compile --generate-hashes` + `pip install --require-hashes`）并隔离解释器环境（`python -I`）。
- **门禁自测必跑**：改动 `tools/*.py` 门禁脚本（如 `check_docs_and_contracts.py`、`pre_commit_check.py`、`*_gate.py`、`style_socket_*.py`）时，CI 与本地终验必须同步跑通 `python tools/test_gates.py` 与 `python tools/test_doc_gate.py`，防止门禁逻辑退化或出现不可达死分支。
- **反环境劫持**：任何构建/门禁脚本严禁读取工作区未受审配置覆写宿主 `HTTP_PROXY`/`HTTPS_PROXY`/`SSL_CERT_FILE`/`PATH`/`PYTHONPATH`/`NODE_OPTIONS`。

## 产物完整性与发版审批红线
- **端到端 SHA-256 校验**：所有发版产物（Android APK、Windows 便携 ZIP、随包二进制资产）上传与下载清单必须校验 SHA-256（如 R2 `X-Expected-Sha256`），`core/` 改动后须核验二进制 Commit 戳防封入过期内核。
- **四眼审批与不可逆操作停机**：推送公开版本、执行强制推送、轮换发版密钥或修改生产发布工作流前，必须经人类维护者明确确认（四眼审批）；严禁在脚本或日志中打印 `MIO_RELEASE_TOKEN`、`RELEASE_PUBLISH_TOKEN` 或签名口令。
