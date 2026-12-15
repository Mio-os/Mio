# ADR-0006: 开放标准 Agent Plugins 1.0.0、SEP-2640 技能与内嵌 QuickJS 沙箱

- **状态**：Accepted
- **日期**：2026-12-15

## 背景
私有插件包格式与外部依赖（强要求用户本机装 Node.js 22+）会割裂生态、提高部署门槛；同时 MCP 扩展能力（Prompts / Resources / Skills）已在行业形成标准。

## 决策
1. **Agent Plugins 1.0.0 标准包规范**：Rust 核统一采用标准 `plugin.json`（含可选 `skills/` 与 `mcpServers`）+ 可选 Mio 扩展 `com.mine.mio/extension.json`（零旧版 `manifest.json` 兼容包袱），并保持三档安全围栏（Tier-3 高危必经 `confirmHighRisk`）与 `http:<domain>` / `ws:<domain>` 细粒度域名权限白名单。
2. **内嵌常驻 QuickJS 运行时**：Rust 核直接内嵌 `rquickjs`，实现零外部 Node.js 依赖、微秒级冷启动并完整打通 `mio.*` 异步宿主桥、常驻 Daemon 与 WebSocket 托管。
3. **SEP-2640 Skills over MCP 与 4 合 1 统一技能目录**：支持 MCP `io.modelcontextprotocol/skills` 能力与 SHA-256 校验，通过 `GET /api/v1/skills/catalog` 与 `skill_list` / `skill` 渐进式披露聚合「自定义 + 插件 + MCP + 内置工具组」四类技能；同步提供工作区 `.mio/hooks.json` SHA-256 零信任门与受控 QuickJS `code_exec`。

## 后果与强约束
- 官方可运行样例插件统一维护于 [examples/plugins/](../../examples/plugins/)，由 Rust 与 JVM 端到端测试直接消费验证。
