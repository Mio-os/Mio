# ADR-0002: 三端 UI 全能力共集与双能力表分离

- **状态**：Accepted
- **日期**：2026-12-15

## 背景
Mio 支持任意客户端壳跨网络热切连接任意平台节点（例如 Windows 桌面端远程连 Android 手机节点，或 Android 手机连云端 Linux 节点）。若客户端按“自身所在操作系统”写死增删业务界面，将导致跨端连接时界面错位或能力丢失。

## 决策
1. **三端 UI 是全能力共集（Union UI）**：Android、桌面端与 Web 外壳均完整实现全平台所有业务能力界面，**禁止按客户端自身操作系统硬编码删减业务功能**。
2. **业务显隐只听 `nodeCapabilities`**：客户端当前展示哪些业务页签、工具组、容器管理与平台操控，100% 取决于**当前所连节点** `/api/v1/info` 下发的 `capabilities`（及细粒度能力探测如 `WorkEnvCapability.supportsContainer`）。连到谁，就适配显示谁的能力。
3. **壳子能力独立归属 `shellCapabilities`**：桌面悬浮桌宠、系统托盘、窗口标题栏、开机自启、Android 流体云通知等纯本机窗口壳特性，由各客户端本地 `shellCapabilities` 声明，绝不混入 `/api/v1/info`。

## 后果与强约束
- 三端标准能力词典（13 项通用核心 + 6 项平台插头）集中定义于 [docs/specs/contracts.json](../specs/contracts.json)，经 `contractGate` 对 Rust、JVM 与 Desktop 三方机械校验。
- 新增平台级业务能力时，必须先在能力词典登记，再由对应节点动态宣告、各端 UI 共集按能力显隐。
