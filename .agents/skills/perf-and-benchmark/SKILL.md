---
name: perf-and-benchmark
description: 在开展 Rust 内核吞吐与查询耗时、Android 冷启动/BaselineProfile/帧率、Desktop 流式时间线渲染延迟、内存泄漏排查、产物体积瘦身，或验证任何“性能优化”是否具备真实统计学意义时使用。
---

# Mio 统计性能基准、三轮 GC 漏检与依赖图最小割瘦身

**核心原则：没有隔离冷启动、零偏置校准与统计置信区间的单次跑分都是噪音；任何“性能优化”或“产物体积瘦身”必须给出可复现前后对照数据。**

详细统计公式、脚本规程与最小割算法见 [references/bundle-mincut-and-bench.md](references/bundle-mincut-and-bench.md)。

## 一、严谨基准测试五条硬纪律

1. **进程冷启动独立样本**：测试冷启动、Rust/SQLite 吞吐或 Android Startup/BaselineProfile 时，每个样本必须在独立全新进程下采集，清除预热串扰；记录硬件、电源模式与操作系统背景负载（含虚拟化环境 **`CPU Steal %`** 监控，超阈值样本整批作废）。
2. **同机 ABBA 交错配对（消除时间漂移）**：对比基线（A）与候选优化（B）时，在同一机器上按 `A → B → B → A` 交错轮次采样，抵消温控降频、后台索引与电源波动导致的单调漂移。
3. **双轮 A/A 零偏置校准**：正式跑 A/B 之前先跑两轮 `A vs A`；若同版本自身差异超过目标优化幅度的 1/3，说明测量噪声过大，必须先收紧隔离环境再测。
4. **`e2e` vs `minimal-server` 差值剥离与 `<2ms` 路由压测**：端到端链路延迟拆分核心开销与框架/I/O 开销（以 `e2e` 减去 `minimal-server` 基线定位真实归因）；高频短路径（`<2ms` 路由/渲染微基准）采用 **`500 serial` 预热/延迟样本 + `5000 load` 稳态吞吐压测**，汇报中位数、P95/P99 与离散度。
5. **诚实披露与归因**：拒绝挑拣最好看的一次截图；未达统计学显著性则如实判定“无显著收益”，不强行合入高复杂度微优化。

## 二、三轮 GC 堆快照内存泄漏排查

排查 Desktop（V8 / Chrome DevTools）或 Android（ART Heap Dump）内存泄漏时：
1. 进入稳态页 → 执行第 1 次强制 GC 并采集 Baseline 快照；
2. 重复执行目标操作（如开关会话、流式输出、切换保活页/节点）`N >= 5` 轮 → 执行强制 GC 采快照 #2；
3. 再重复同操作 `N` 轮 → 执行强制 GC 采快照 #3；
4. 仅锁定在 **#1 → #2 → #3 连续单调净增长** 的对象分配簇，追踪其最短 GC Root 引用链（常见元凶：未退订 SSE/事件监听、保活页过期闭包、未释放 `ImageLoader`/Canvas 缓存、未清理子进程句柄）。

## 三、依赖图最小割产物体积瘦身（Bundle / Binary Slimming）

对 Desktop 前端 Bundle、Android APK/DEX 或 Rust 二进制做系统瘦身时，按 [references/bundle-mincut-and-bench.md](references/bundle-mincut-and-bench.md) 执行「**Louvain/Leiden 社区发现 → SCC 强连通缩点 → 超源汇保护边有向 s-t 最小割 → `Provisional Cut` 验证落地**」，优先切除低代价却拉入整片重依赖子树的关键桥边。
