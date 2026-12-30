# 严谨性能基准规程与依赖图最小割（Min-Cut）瘦身手册

## 目录
- [一、同机 ABBA 交错配对、A/A 校准与 `e2e vs minimal-server` 剥离](#一同机-abba-交错配对aa-校准与-e2e-vs-minimal-server-剥离)
- [二、高频 `<2ms` 路径压测与 `CPU Steal %` 污染熔断](#二高频-2ms-路径压测与-cpu-steal--污染熔断)
- [三、依赖图最小割（Louvain/Leiden + 有向 s-t Min-Cut + SCC + Provisional Cut）](#三依赖图最小割louvainleiden--有向-s-t-min-cut--scc--provisional-cut)

---

## 一、同机 ABBA 交错配对、A/A 校准与 `e2e vs minimal-server` 剥离

1. **双轮 A/A 零偏置校准**：
   - 在完全相同的构建参数、电源计划与空闲机器上，先执行 `A1 → A2` 两轮同代码对照；
   - 计算两轮中位数差值 `|median(A1) - median(A2)| / median(A1)`：若大于预期收益的 `1/3`（或 `> 2%`），先关闭无关后台服务、固定电源模式与绑核后再进入正式实验。
2. **ABBA 交错配对采样**：
   - 正式对比严格采用对称块 `A → B → B → A`（每块独立冷启动进程），重复至少 `k >= 5` 组（共 `>= 20` 个独立块），用配对差值（Wilcoxon / 配对 bootstrap 置信区间）判断改善是否真实显著，而非被笔记本发热降频欺骗。
3. **`e2e` vs `minimal-server` 差值剥离**：
   - 同时测量完整业务链路 `T_e2e` 与剔除业务逻辑的极简回声/空骨架基准 `T_minimal`；
   - 纯净业务/框架归因耗时 `ΔT = T_e2e - T_minimal`，防止把 OS TCP/进程调度噪声误算到优化成果或掩盖真实热点。

## 二、高频 `<2ms` 路径压测与 `CPU Steal %` 污染熔断

- **`<2ms` 极短路径双段压测**：
  - **串行延迟段（`500 serial`）**：预热完成后连续执行 `500` 次严格串行请求/渲染，记录 `P50 / P95 / P99 / Max` 与抖动（IQR），避免并发排队掩盖单次真实延迟；
  - **稳态负载段（`5000 load`）**：在目标并发度下执行 `5000` 次持续压测，核查尾延迟退化、GC 停顿尖刺与内存水位稳定性。
- **`CPU Steal %` 与降频熔断**：
  - 在容器/云 CI/虚拟化宿主机跑基准时同步采集 `CPU Steal %`（以及宿主机频率/降频事件）；任一采样窗口若 `CPU Steal % > 1.0%` 或发生明显热降频，标记该轮样本为污染数据并重跑，绝不纳入有效对照表。

## 三、依赖图最小割（Louvain/Leiden + 有向 s-t Min-Cut + SCC + Provisional Cut）

针对 Desktop Bundle、Android 依赖树或 Rust Crate 依赖图做体积瘦身，避免凭直觉零敲碎打：

1. **构建精确依赖有向图 $G=(V, E)$**：
   - 节点 $v \in V$ 标注实测产物贡献字节数 `size(v)`（如 Rollup/Vite Visualizer、Cargo Bloat、APK Analyzer）；
   - 有向边 $u \to v$ 表示模块 $u$ 静态引入 $v$。
2. **SCC 强连通分量缩点**：
   - 先运行 Tarjan 算法将循环依赖环压缩为单个 SCC 超级节点（环内模块同生共死，必须先破环或整体迁出），得到无环 DAG。
3. **Louvain / Leiden 社区发现**：
   - 在依赖图上执行 **Louvain / Leiden** 社区划分，识别出高内聚但体积沉重的独立功能簇（例如某重型图表库、多语言高亮语言包或可懒加载设置页子树）。
4. **超源/超汇保护边有向 s-t 最小割（Directed s-t Min-Cut）**：
   - 构造超源点 $S$ 指向所有首屏必需核心入口（边权设为 $\infty$ 作为**保护边**，确保核心链路不可被割断）；
   - 构造目标重型社区/待瘦身子树指向超汇点 $T$（节点容量按改造成本/引用点数加权）；
   - 求解有向 s-t 最小割，找出**切断边数最少、改造成本最低却能将整片重依赖子树移出首屏/主包的精确桥边集合**。
5. **`Provisional Cut`（试探割）验证落地**：
   - 先把最小割输出标记为 **`Provisional Cut`**，通过动态 `import()`、特征门控或模块拆包在隔离分支实做；
   - 重新生成真实生产产物（`pnpm.cmd build` / Release APK / `--release` 二进制），实测确认该子树确实从主包剥离且净体积下降与模型预测一致后，再转为正式提交。
