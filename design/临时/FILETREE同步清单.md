# FILETREE 同步清单（本轮 ①②④⑤⑥ 改动）— 待清洗路收工后一次性落地

> 只列**新增/删除/改写**条目；未列的改动文件若树内描述已覆盖现状则不动。
> 落地前必须等 `FILETREE.md` 的历史噪音清洗路收工（同文件互斥）。

## 根文件
- `build.gradle.kts`：改写 → 追加「含 `lineGate` 任务：行数门机械校验（单 .kt 300 硬失败 / `*Screen.kt` 200 软告警；判据 ops.md §4.3，豁免 §4.1 名册；不挂 check）」
- `CLAUDE.md`：行数行改为「单 Composable 60 / Screen 文件 200（软上限·超出即重构）/ 单 .kt 300（硬·超出即拆文件）；机械自查 `gradlew lineGate`」——树内若只写「全局铁律速览」可不改

## app/
- `app/src/main/java/com/mine/minechat/MineChatApp.kt`：改写 → 追加「onCreate 最先 `MineLog.install`（汇点装到 android.util.Log，须先于 startKoin）」

## core/model/
- 新增 `log/MineLog.kt` ✅（已落地）
- 新增 `cache/SynchronizedLruCache.kt`：有界 LRU 原语（accessOrder 逐出 + 单锁互斥；core/feature 两侧共用的唯一实现，替代四处同形手写缓存）
- 新增测试 `SynchronizedLruCacheTest.kt`：逐出顺序 / get 刷新保活 / 容量上界 / clear / 非法容量 / 并发冒烟

## core/domain/
- 新增 `task/CompressionDecision.kt`：判定产物词汇表（Trigger / SkipReason 六值 / FoldPlan+applyTo / Decision）
- 改写 `task/CompressionPlanner.kt`：去 Decision/FoldPlan 结构描述，指向新册；保留判定顺序契约 / rulerTokens / 四道门禁 / Manual 豁免 / effectiveTargetTokens / chunks
- 改写 `prompt/regex/RegexPatternCache.kt`：改用 `core:model` 的 `SynchronizedLruCache`（键 = findRegex 原文；只缓存编译成功产物；容量 256）
- 测试区：删 `PresetBehaviorTest.kt` 一行；补三行（`PresetExpanderBehaviorTest.kt` 3 例 / `PresetMapperBehaviorTest.kt` 10 例 / `PresetTestSupport.kt` 夹具）
- `StPresetMapper.kt` / `PresetExpander.kt`：条目文字不变（只改了 KDoc 交叉引用）

## core/repository/
- 新增 `MessagePartMapping.kt`：`message_part` 行 ↔ ChatMessagePart 唯一互转点（读侧 else 收容未知 type 且只记一行 W；护栏 = MessagePartTypeCoverageTest）
- 新增 `MessageSummaryOps.kt`：摘要行增删事务体（insert 三道门卫 / unfold 先改挂回再删）
- 改写 `MessageRepositoryImpl.kt`：400 → 258 行；分片互转与摘要事务已外移
- 改写 `Mappers.kt`：未知 role 值经 `MineLog.w` 可见（行为仍是默认 Assistant）
- 新增测试 `MessagePartTypeCoverageTest.kt`（常量集↔样本表↔读分支三方对拍 + 已知分片零日志）、`ChatRoleMappingCoverageTest.kt`、`CapturingLogSink.kt`

## core/workenv/
- 改写 `WorkEnvFileRepositoryImpl.kt`：`io(op)` 收敛点——CancellationException 先重抛，其余收敛 null/false 并落 `MineLog.w`（带操作名）

## feature/chat/
- 改写 `message/parts/richtext/ImageSaver.kt`：每处吞失败分支落 `MineLog.w`（阶段 + src 截断前缀）
- 改写 `message/parts/richtext/HighlightCache.kt`、`MarkdownParseCache.kt`、`message/DisplayRegexPartCache.kt`：改用共享原语
- 改写 `LruMap.kt`：KDoc 交叉引用改指共享原语（**不加锁版**仍归本类）

## feature/workenv/
- 改写 `WorkEnvDetailScreen.kt`：212 → 59 行薄壳；UI 移入 `component/WorkEnvDetailContent.kt`（新增）
- 改写 `WorkEnvDetailUiState.kt` / `WorkEnvDetailViewModel.kt`：三处失败塞 `errorText`（@StringRes）→ Screen 弹一次并清位
- `res/values/strings.xml`：新增 read/list/delete 三句失败文案

## feature/settings/
- 改写 `SettingsThemeConfigScreen.kt`：313 → 147 行
- 新增 `component/ThemePresetSection.kt`、`component/CustomThemeSection.kt`

## feature/netcapture/
- 改写 `component/NetworkLogDetailSheet.kt`：307 → 135 行（外壳）
- 新增 `component/NetworkLogDetailTabs.kt`：三页签内容 + 行级子件

## design/ 区
- `claude/ops.md`：§4.3 新增「机械门（./gradlew lineGate）」条款
- `claude/architecture.md`：§5.4 repository 树 + §6.1 core:model（log/ 与 cache/ 两个零依赖基础设施子包）
- `docs/待办清单.md`：新增 #22（Screen 软上限欠账清单）
- `docs/工作环境实现.md`：§3 文件面补用户侧失败态；§10 索引 21 → 22 文件
- `docs/性能/性能技术实现.md`：§3.5 补「预期内失败的统一落点（MineLog）」；§3.2/§3.3/§12（缓存原语收敛）待 ⑤ 报告后补