# core:knowledge — 模块铁律（进入本目录自动加载）

> 知识库引擎（RAG 形态 A）。权威方案档案 = `design/功能/RAG检索/方案.md`（v3.1）；模块详述 = `design/claude/architecture.md` §7。

1. **独立桶 `knowledge.db`**（version=1，三表 knowledge_base / knowledge_document / knowledge_chunk，FK CASCADE 库→文档→块）——**不碰主库 MineChatDatabase**；主库侧只有 assistant.knowledge_base_id 软引用列（''=未绑定，删库不回清）。
2. `fallbackToDestructiveMigration` 属**有意为之**（派生数据可重建）——**与主库现行预览期口径同款**（schema 变更 = bump version + 清库重建，不写迁移；详版 `design/claude/architecture.md` §5.1 末），勿当异常"修复"。
3. **唯一暴露面 = 显式工具 `search_knowledge`**（R1：检索结果只走 Tool.invoke 文本通道回炉）。**零隐式注入 prompt 管线、与 ST 四件套零接触**（铁律全文 `design/claude/st-boundary.md`）。
4. 绝不自动存聊天记录（形态 A 只收手动导入文档）；形态 B（聊天历史 RAG）表结构已预留，**纯增量、未实施，动手前须用户明令**。
5. 工具全失败态返回可读错误文本，**绝不抛异常**；精排（/rerank）为可选增强，失败降级不阻断检索。
6. 依赖边界：只准依赖 `core:model` + `core:domain`（实现 KnowledgeBase/KnowledgeIndex 两接口）；禁止依赖 app/feature，禁止放 UI。
7. JVM 单测在 `src/test/`（ChunkerTest 6 例 + SearchMathTest 6 例）；动切块/检索数学后必须跑。
