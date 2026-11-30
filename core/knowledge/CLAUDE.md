# core:knowledge — 模块铁律（进入本目录自动加载）

> 知识库引擎（RAG 形态 A）。权威方案档案 = `design/功能/RAG检索/方案.md`（v3.1）；模块详述 = `design/claude/architecture.md` §7。

1. **独立桶 `knowledge.db`**（四表，版本以 KnowledgeDatabase.kt 为准；FK CASCADE 库→文档→原文分段与索引块）——**不碰主库 MioDatabase**；主库侧只有 assistant.knowledge_base_id 软引用列（''=未绑定，删库不回清）。
2. 自 Beta 1（`0.0.1-beta.1`）起 `knowledge.db` 以 `v1` + `exportSchema = true` 锁定基线并已移除 `fallbackToDestructiveMigration`；后续 schema 变更须递增版本号、编写正式 Room `Migration` 并保留导出的 schema JSON（详版 `design/claude/architecture.md` §5.1 末）。
3. 知识检索经显式工具 `search_knowledge` 或用户启用的回答前检索动作使用。动作与工具共用 KnowledgeIndexRepository，回答前结果只由生效预设的显式宏放入当前 Run。零隐式注入。
4. 绝不自动存聊天记录（形态 A 只收手动导入文档）；形态 B（聊天历史 RAG）表结构已预留，**纯增量、未实施，动手前须用户明令**。
5. 工具全失败态返回可读错误文本，**绝不抛异常**；精排（/rerank）为可选增强，失败降级不阻断检索。
6. 依赖边界：只准依赖 `core:model` + `core:domain`（实现 KnowledgeBase/KnowledgeIndex 两接口，KMP `android` + `jvm`）；禁止依赖 app/feature，禁止放 UI；NDK/CMake USearch JNI 归 `core:knowledge-android`。
7. JVM 单测在 `src/jvmTest/`（`:core:knowledge:jvmTest`），覆盖切块、检索数学及原文、FTS4/CJK、索引和级联删除的 Room 生命周期。
