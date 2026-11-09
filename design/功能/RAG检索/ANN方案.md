# RAG 检索 ANN 索引 — 设计方案（v1.0）

> 状态：**v1.0 成稿待拍板（2026-11-09 立项，零代码）**——D1–D5 全部给出推荐值，**待用户拍板后动源码**；实施任务见本目录分家台账（全局 #80）。
> 与 v3.1 的关系：`方案.md`（v3.1）§7.2 末段「零 ANN / 零 native」与 §12.3「不建 ANN」的**「零 ANN」半条由本方案按用户 2026-11-09 明令接棒修订**；§12.3 的「**零 schema 变更**」半条**继续有效**（本方案零 schema）。v3.1 档案已冻结，不回改，历史口径以 ChangeLogs 本条为准。
> 一句话：大库检索从「每检全量载入 + 暴力精确余弦」升级为「**门槛闸双路径**」——候选块数 ≥ GATE 才启用 **纯 Kotlin HNSW 内存快照**（近似召回 + 精确重打分），门槛以下现行暴力路径**逐字不动**；索引 = 纯内存衍生品（不进 knowledge.db、不落盘、写路径失效即弃）。

---

## §1 目标与拍板（D1–D5，全部有推荐值，待批）

| # | 拍板点 | 推荐 | 理由与备选 |
|---|---|---|---|
| D1 | 算法选型 | **HNSW** | 召回质量高、参数少（M/efC/ef 三件）、对聚簇数据稳；IVF 的 nlist/nprobe 调参碎、换配置需重训 k-means。备选 IVF 仅在「构建成本实测不达标」时重议 |
| D2 | 实现形态 | **纯 Kotlin 自研** | 守住本仓既定「零 native」线（§7.2 末段）：无 .so、无 ABI 矩阵、无二进制溯源负担；JVM 单测可复现（固定种子）。备选 hnswlib/usearch JNI = 引 native 链 + NOTICE 溯源 + NDK 构建，**本方案不启用**；实测构建过慢再另立档案 |
| D3 | 启用门槛 GATE | **候选块数 ≥ 10,000 才走 ANN** | v3.1 §7.2 实测口径：1 万块暴力 ≈ 几十毫秒——门槛以下 ANN 无可感知收益还引入近似性；门槛以上 BLOB 全量载入（40MB+）与 CPU 线性增长开始咬人。常量进 companion，实测可调 |
| D4 | 索引生命周期 | **内存不可变快照 + 写路径失效 + 懒构建 + LRU（2 条 / 单索引 64MB 预算）** | 不可变快照 ⇒ 读零锁、无墓碑/增量插入机器；懒构建 = 批量导入天然去抖（不逐文档重建）；超预算/构建失败自动回落暴力路径。**不落盘**：落盘 = 换模型全废 + 双份存储 + 一致性债，纯内存随建随弃最干净 |
| D5 | schema | **零变更** | 沿用 §12.3 硬边界：knowledge.db 加表 = bump version = destructive 清库 = 已付费向量全丢。索引不进 knowledge.db；DB 侧唯一新增 = `KnowledgeChunkDao` 一条 **COUNT 投影查询**（同 WHERE 不读 BLOB，不改表） |

## §2 现状核实（已核实，零推测）

- **现行检索链**（`KnowledgeIndexRepositoryImpl.doSearch`）：embed(query) 带 `QueryVectorCache` → `getCandidateVectors`（投影 `SELECT id, embedding` + model/dim 过滤下推 SQL，**全量 BLOB 载入内存**）→ `Cosine.similarityPrepared` 暴力精确余弦（查询范数只算一次）→ 阈值 → 粗排 topK×4 → 可选 /rerank（失败降级）→ topK。JVM 单测 20 例全绿。
- **瓶颈数学**：成本 = N 块 × D 维。10k×1024 维 = **40MB BLOB 每检索全量载入** + 10M 乘加 ≈ 几十毫秒；50k×1024 = **200MB 载入**——Android 应用堆上不止慢，还脆（OOM 风险）。**大库的真瓶颈是每检全量 BLOB 载入，其次才是乘加**——ANN 快照路同时消掉两者（检索期 DB 只读最终命中正文几行）。
- **硬边界**：knowledge.db version=1 + `fallbackToDestructiveMigration`（§12.3 明令「不建 ANN / 向量索引结构、不给 model/dim 加索引」——本次只破「零 ANN」半条，「零 schema」半条继续有效）。
- **写路径全图**：内容写点全在 `KnowledgeIndexRepositoryImpl`（importFile / retryDocument / deleteDocument / rebuild，向量回填在 embedBatches 逐批）；**配置写点**（换嵌入模型/维度）在 `KnowledgeBaseRepositoryImpl`——D4 的键设计让配置面零接线（见 §3.3）。
- **既有口径**：零 native（§7.2 末段）；「不检索时零常驻」（§7.3——本方案对大库打破此条，见 §5 知情项 2）；结果集逐比特对拍文化（§12.2）。

## §3 实施设计

### 3.1 总形态：门槛闸双路径

```
doSearch(kb, query):
  queryVector = embed(query)（带缓存，不变）
  count = chunkDao.countCandidates(kbId, model, dim)        // 新增 COUNT 投影（同 WHERE，不读 BLOB，毫秒级）
  ── count < GATE ──────────────────────────────────────
  │   现行暴力路径逐字不动（getCandidateVectors → 全量 similarityPrepared）
  ── count ≥ GATE ───────────────────────────────────────
  │   index = annRegistry.getOrBuild(kbId, model, dim, count)
  │       miss      → 一次性 getCandidateVectors 全量载入 → 建 HNSW 快照（Default 调度器）
  │       超预算    → 返回 null → 回落暴力路径
  │       构建抛错  → runCatching 接住 → 回落暴力路径（守卫只设这一道，在入口）
  │   recall = index.search(queryVector, ef=R)             // R = max(topK×4, 200)
  │   scored  = recall 逐条 Cosine.similarityPrepared 精确重打分
  │             // 图导航与重打分同一函数、同一查询范数 ⇒ 分数与暴力路同源
  ↓
  阈值 → 粗排 topK×4 → 可选 rerank → topK → getTextsByIds 只取进池正文（全下游与现行完全一致）
```

- **小于门槛 = 行为零变化**：现行路径一行不改，既有 20 例单测即其回归凭证。
- **大于门槛 = 近似召回 + 精确重打分**：ANN 只负责把「全库精算」砍成「召回池精算」；最终说「像不像」的仍是精确余弦（再往上 rerank 照旧）。

### 3.2 HNSW 规格（纯 Kotlin，`search/ann/Hnsw.kt`）

| 项 | 取值 | 说明 |
|---|---|---|
| M / efConstruction | 16 / 200 | 论文常用档；efC 换构建质量 |
| ef（检索束宽） | = R（召回池） | R = max(topK×4, 200) |
| 近邻度量 | 余弦相似度（越大越近） | 建库时逐块预计算范数；导航与重打分**复用 `Cosine.similarityPrepared`**——同一函数同一求和次序，召回池内分数与暴力路位级同源 |
| 层分配 RNG | 固定种子（常量） | 构建可复现 ⇒ JVM 单测可断言确定性 |
| 邻居选择 | 启发式（论文 Alg.4） | 聚簇数据召回显著稳于朴素 top-M |
| 可变性 | **build 后不可变快照** | 无增量插入/无墓碑：写路径一律失效重建（§3.3）——简单性优先，删掉整套增量维护机器 |
| 数据结构 | `Array<FloatArray>` 向量 + `FloatArray` 范数 + 分层 `Array<IntArray>` 邻接 + 入口点/顶层 | 约 D×4B + 4B + ~260B 边/块 |

### 3.3 AnnRegistry（`search/ann/AnnRegistry.kt`，模块内部件，不进 DI 面）

- **键 = (kbId, model, dim)**：换嵌入模型/改维度 ⇒ 键变 ⇒ 自然 miss 重建，**配置面（KnowledgeBaseRepositoryImpl）零接线**；旧键条目由 LRU 自然逐出，永不会被错用。
- **写路径失效（守卫设在唯一入口）**：`embedDocument` 成败收尾 / `deleteDocument` / `rebuild` 三处各一行 `invalidate(kbId)`。绕过正常写路径直改 DAO 是写的人自己的问题，不为它多写一行读侧校验（零冗余防线）。
- **并发**：构建走 `Dispatchers.Default`，per-kb Mutex 只锁构建（并发检索等首个构建完成）；快照不可变 ⇒ 检索读零锁。检索进行中同库被失效 ⇒ 本轮在旧快照上完成（最坏漏掉并发导入的新块，下一轮重建），可接受。
- **预算与逐出**：单索引字节预算 64MB（count×(D×4+4+边) 估算，超则 getOrBuild 返回 null 回落暴力）；LRU 2 条。常量进 companion，实测可调。

### 3.4 文件清单（全在 core:knowledge，依赖边界零变化）

```
search/ann/Hnsw.kt                        # 纯 Kotlin HNSW：build(ids, vectors) → search(query, ef) → top-R (id, sim)
search/ann/AnnRegistry.kt                 # per-KB 登记：键 (kbId, model, dim) + LRU + 字节预算 + 写路径失效 + getOrBuild
dao/KnowledgeChunkDao.kt                  # +countCandidates：COUNT 投影（与 getCandidateVectors 同 WHERE，不读 BLOB）
KnowledgeIndexRepositoryImpl.kt           # doSearch 双路径分支 + 三处 invalidate（每处一行）
src/test/…/search/ann/HnswIndexTest.kt     # 召回率/确定性/边界
src/test/…/search/ann/AnnRegistryTest.kt  # 键变重建/失效重建/LRU 逐出/超预算 null
```

### 3.5 诊断统计与对外合同

- `KnowledgeSearchResult` **字段与结构零变化**：ANN 路 `candidateCount` = COUNT 值（便知）；`bestScore` = **召回池内**精确重打分最高（非全库最高——语义变化，知情项 1）；`embeddedCount` 不变。
- 工具（search_knowledge）/UI/feature 层**零感知**——本项无任何 UI 面（§0.0① 天然合规）。

## §4 验收口径

| 门 | 判据 |
|---|---|
| 单测（新） | HnswIndexTest：① 合成聚簇数据（固定种子，如 5k×64 维 20 簇）召回池 vs 暴力 top-R **召回率 ≥95%**；② 同种子两次构建检索结果逐条相同（确定性）；③ 边界：1 块、全同向量、空查询范数。AnnRegistryTest：① 键变 → 重建；② invalidate → 下轮重建；③ LRU 逐出；④ 超预算返回 null |
| 单测（旧） | 既有 20 例（Chunker 6 + QueryVectorCache 5 + SearchMath 9）**零回归**；动检索数学后必须跑（core:knowledge/CLAUDE.md 第 7 条） |
| 构建 | `:core:knowledge:testDebugUnitTest` 全绿 + `:app:compileDebugKotlin` + `gradlew lineGate` 全绿 |
| 行为口径 | count < GATE 与现行**逐字一致**（既有测试即凭证）；count ≥ GATE = 近似召回 + 精确重打分，阈值/topK/rerank 语义不变 |
| 真机 | 无 UI 面；大库实测归用户（可选造 >1 万块测试库验证召回与延迟） |

## §5 风险与知情项（如实记账）

1. **近似性**：召回 <100%，阈值边缘的块可能漏；`bestScore` 从「全库最高」变「召回池最高」。这是 ANN 的固有代价，门槛闸把它限制在大库。
2. **常驻内存**：对 ≥GATE 的库打破「不检索时零常驻」（§7.3）——索引常驻上限 = LRU 2 条 × 64MB 预算；LRU + 预算超限回落暴力双保险。
3. **构建成本**：纯 Kotlin 构建 1 万块×1024 维估**数秒~十几秒**（实测为准），懒构建 ⇒ 改库后**首次检索**一次性支付；批量导入不逐文档重建（懒 = 天然去抖）。
4. **规模上限仍有限**：内存快照路线上限 ≈ 64MB 预算 ≈ 1.5 万块（1024 维）/ 2 万块（768 维）；更大需量化（PQ）或落盘索引——**远期另立方案，本方案不解决**。
5. **现实使用大多在门槛下**：手动导入场景多数库 <1 万块 ⇒ ANN 长期休眠。如实记账：**若用户实际库规模长期不达门槛，本项不产生任何可感知收益**——它是大库前瞻基建，不是当前性能修复。当前检索无已知性能投诉（性能债务台账无 RAG 检索条目）。
6. **零 native 保持**：不引 hnswlib/usearch；若实测构建过慢，native 备选需另立档案（ABI 矩阵 + NOTICE 溯源 + NDK 链），本方案不启用。

## §6 实施记录

（待拍板后按分家台账 T1–T4 追加；完工即冻结。）
