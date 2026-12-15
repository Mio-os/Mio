# Changelog

本文件按 [Keep a Changelog](https://keepachangelog.com/) 记录重要里程碑与架构变更（2026-12-15 之前历史文档与日志均完整保留于 Git 历史，随时可查）。

## [Unreleased]

### Fixed
- **Rust 核 WorkEnv 全量对齐（4 项差距闭环）**：
  - 容器节点 `WorkEnvStore` 文件视图（列表/读取/统计/导出 ZIP）经 `LinuxEnvBackend::container_rootfs_dir` 严格指向已安装容器的 `envs/<id>/rootfs/`（未安装返 404/0 统计，绝不回落空 `files/`），并全线改用 `symlink_metadata` 防软链越界与目录环；
  - `runner/mod.rs` 目录优先级改回 `Workspace` 永远优先于 `WorkEnv`，彻底移除 `runner/ports.rs` 中误杀 `workenv_shell` 的废弃 `nativeShell=false` 拦截；
  - 新增 `HostFsBackend` 平台插槽与 Android JNI 桥，对齐手机默认工作目录（授权后 `/storage/emulated/0/Mio`）及 `/api/v1/workenvs/fs/*` 手机存储/Shizuku/Root 目录根；
  - 拆分 `shell_tools.rs` 补齐 Android `adb`（Shizuku）/ `root`（su）特权执行轨（严格沙箱下禁止特权轨绕过），并在 `target="container"` 未绑 `workenvId` 时明确报错防串容器。

### Changed
- **项目管理与文档体系重置**：全面退役旧 `design/` 目录（历史档案保留于 Git），按行业通用 Monorepo 标准建立根目录 `docs/`（`architecture/`、`specs/`、`adr/`、`guides/`、`plans/`）、`ARCHITECTURE.md`、`CHANGELOG.md` 与 `examples/plugins/`，并将 `AGENTS.md` / `CLAUDE.md` 收口为精简总入口。
- **新增文档与跨端契约机器门禁**：落地 `tools/check_docs_and_contracts.py` 与 Gradle `docGate` / `contractGate`，机械校验权威文档结构、源码锚点零断链及 Rust / JVM / Desktop 三方能力词典与 SSE 作用域逐字一致。
- **确立核心 ADR 基线**：从当前真实源码从零起草 `ADR-0001` 至 `ADR-0006`，明确双核同协议、三端 UI 全能力共集、工作区/工作环境解耦与 OS 沙箱、单轨时间线与 SSE Delta、多节点四层隔离、开放插件 1.0.0 与 SEP-2640 技能标准。
