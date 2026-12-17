# 技术债与架构熵减台账（Tech Debt Tracker）

> **维护方式**：由 `python tools/entropy_gc_audit.py` 自动巡检刷新客观指标，并记录已排期/待收口的结构性技术债。

## 当前已清零重点债务（2026-12-18）

- [x] **Wave 1 + Wave 2 十大散落 `if` 与死逻辑家族**（92 个文件已合并至 `main`：`ToolExposureTier` / `ToolAccessPolicy` / `EffectiveSessionConfig` / `ToolDescriptor` / `PluginRiskClassifier` / `VoiceProtocol` / `MEDIA_PROTOCOL_SPECS` / `WorkEnvPlatformBehavior` / `evaluate_approval` / 11 层嵌套拍平）。

## 活跃追踪项（自动巡检基线）

<!-- ENTROPY_GC_REPORT_START -->
- **巡检时间**：2026-12-18 01:18 · **扫描生产文件**：2759 个
- **超硬门文件（必须归零）**：0 个
- **超 85% 行数预警区文件（下一批拆薄候选）**：55 个
- **生产代码债务标记**：TODO=1 · FIXME=0 · HACK=0 · XXX=0
- **契约覆盖基线**：Rust DTO 299（TS 自动生成 296，Kotlin 核验 276）· HTTP 路由 277（双核互通 261）

### 行数超 85% 预警热点（Top 15）

| 文件 | 当前行数 | 硬上限 | 占比 |
|---|---:|---:|---:|
| `core/agent/src/main/java/com/mine/mio/core/agent/runtime/ChatAgentPorts.kt` | 599 | 600 | 99.8% |
| `core-rs/crates/mio-kernel/src/creation_profiles.rs` | 798 | 800 | 99.8% |
| `core-rs/crates/mio-kernel/src/plugin_host.rs` | 798 | 800 | 99.8% |
| `desktop/src/store/chatStore.ts` | 594 | 600 | 99.0% |
| `desktop/src/features/provider/VoiceProvidersSection.tsx` | 592 | 600 | 98.7% |
| `feature/chat/src/main/java/com/mine/mio/feature/chat/pipeline/ChatPresentationPipeline.kt` | 591 | 600 | 98.5% |
| `desktop/src/shell/DesktopFolderFrame.tsx` | 590 | 600 | 98.3% |
| `core-rs/platforms/desktop/src/cdp_browser.rs` | 786 | 800 | 98.2% |
| `core-rs/crates/mio-knowledge/src/memory_db.rs` | 785 | 800 | 98.1% |
| `desktop/src/features/tools/McpServersPanel.tsx` | 587 | 600 | 97.8% |
| `feature/chat/src/main/java/com/mine/mio/feature/chat/ChatTimelineStore.kt` | 587 | 600 | 97.8% |
| `core-rs/crates/mio-tools/src/device_tools.rs` | 781 | 800 | 97.6% |
| `desktop/src/store/chatMessageActions.ts` | 583 | 600 | 97.2% |
| `core-rs/crates/mio-kernel/src/plugin_host_helpers.rs` | 775 | 800 | 96.9% |
| `core-rs/crates/mio-kernel/src/actor.rs` | 774 | 800 | 96.8% |
<!-- ENTROPY_GC_REPORT_END -->
