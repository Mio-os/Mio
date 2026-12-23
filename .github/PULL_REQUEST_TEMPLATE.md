## 变更摘要

<!-- 用 2-3 句话说明本次改动的背景、根因与核心结果 -->

## 影响范围

- [ ] `core-rs/`（Rust 无头真核 / 平台插头）
- [ ] `app/` · `core/` · `client/` · `feature/` · `platform/`（Android 端）
- [ ] `desktop/`（Desktop / Web 外壳）
- [ ] `website/`（官网与 R2/D1 分发站）
- [ ] `docs/` · `tools/` · `.github/`（文档、契约与门禁）

## 验证与门禁自查

- [ ] 文档、契约与卫生：`python tools/check_docs_and_contracts.py` & `python tools/test_gates.py`
- [ ] Rust 真核（如涉及）：`cd core-rs; cargo test --workspace` & `cargo clippy --workspace --all-targets -- -D warnings`
- [ ] Android（如涉及）：`./gradlew :app:compileDebugKotlin :core:remote:test lineGate architectureBoundaryGate popoverGate dimensGate`
- [ ] Desktop（如涉及）：`cd desktop; pnpm check; pnpm build`
- [ ] Website（如涉及）：`cd website; pnpm test; pnpm build`

## 红线确认

- [ ] 涉及协议、能力表、DTO、SQLite Schema 或核心状态机时，已同步更新 `docs/` 与机器契约
- [ ] 未包含 `keystore/`、`website/.env.local`、`.env*`、`local.properties` 等任何敏感文件
- [ ] 涉及真实 Bug 修复时，已补齐复现测试并同步归档至 `docs/guides/pitfalls.md`
