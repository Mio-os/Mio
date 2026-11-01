# 探针归档（非测试源集）

这些文件原本住在 `feature/chat/src/test/` 下，是**人工取证探针**：只打印/落盘对比，不做断言，
且部分读 `D:\Mine\_dsh_repro\...` 这类本机绝对路径，跨机不可复现、永远绿、污染单测计数。

P1-5（2026-11-01）把它们移出 test 源集，归档在此：

- `FenceProtectVariantProbe.kt`
- `ParagraphGapProbe.kt`
- `ParagraphLedgerProbe.kt`
- `Round2SwallowProbe.kt`
- `StatusBlockReproProbe.kt`
- `StreamingDetailsShapeProbe.kt`
- `StreamingTagSwapProbe.kt`

**保留在测试源集里的**：`HtmlPassthroughProbeTest`（renderengine 模块规则规定的回归门，见
`core/renderengine/CLAUDE.md` §8）与 `DisplaySkinFlipProbe`（有真实断言）。

要复用探针：复制回 `feature/chat/src/test/.../richtext/` 临时跑，跑完删除；不要长期留在源集。
