## 变更摘要

<!-- 用 2-3 句话说明本次改动的背景、根因与核心结果 -->

## 影响范围

- [ ] `core-rs/`（Rust 无头核心 / 平台适配层）
- [ ] `android/`（`app/` · `api/` · `client/` · `feature/` · `platform/`，Android 客户端）
- [ ] `desktop/`（Desktop / Web 客户端）
- [ ] `website/`（产品官网与 R2/D1 分发站）
- [ ] `docs/` · `tools/` · `.github/`（文档、契约与门禁）

## 验证与门禁检查

- [ ] 文档、契约与代码卫生：`python tools/check_docs_and_contracts.py`、`python tools/test_gates.py`、`python tools/test_doc_gate.py`
- [ ] Rust 核心（如涉及）：`cd core-rs; cargo test --workspace` & `cargo clippy --workspace --all-targets -- -D warnings`
- [ ] Android（如涉及）：`cd android; .\gradlew.bat :app:compileDebugKotlin :api:remote:test --rerun lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`
- [ ] Desktop（如涉及）：`cd desktop; pnpm check; pnpm build`
- [ ] Website（如涉及）：`cd website; pnpm.cmd test; pnpm.cmd build`

## 提交前核对

- [ ] 涉及协议、能力表、DTO、SQLite Schema 或核心状态机时，已同步更新 `docs/` 与机器契约
- [ ] 未包含 `keystore/`、`website/.env.local`、`.env*`、`android/local.properties` 等敏感文件
- [ ] 涉及缺陷修复时，已补充回归测试（可静态检测的同类问题同步补充门禁）
