# ExecPlan: Turn-Level Header + Right-Side Process Pill + Fused PC-Aligned Bubbles & Role Parsing Fix

## Purpose / Big Picture
Deliver four connected fixes & UI upgrades approved by the user (`1A` + `2A` + fused PC-aligned bubble language) and `prior-art-auditor` (`bf5333b2`, `CLEARED_WITH_MODIFICATIONS`):
1. **Fix `ChatRole` / `ReceiptPlacement` / `source` DB Parsing Bug (Rust + JVM)**: Case-sensitive `ChatRole::parse_db` silently turned `"USER"` messages into `ChatRole::Assistant`, causing user prompts to render left-aligned as assistant bubbles AND hiding the `重试` (`Chat_Retry`) button because `hasUserMessage` became `false` (`isGreeting = true`). Fix case-insensitive parsing with structured warning logging in both Rust (`mio-model` + `mio-db`) and JVM (`core:repository` + `core:kernel`).
2. **Android Turn-Level Header + Header-Right `TurnProcessPill` (Option 1A)**: Each Agent Turn renders **at most ONE** `MessageHeader` at the Turn head (left = Avatar + Name + Time; right = compact `TurnProcessPill` representing the **entire Turn's** thinking, tools, hooks, and intra-turn continuation events). During pre-prose streaming, the Turn header mounts immediately with surging avatar + live-pulsing right-side pill (zero empty bubble card below); retire redundant floating `LiveExecutionPill` and in-bubble `ProcessTriggerRow` completely so bubble interiors hold **100% pure content** (prose + cards).
3. **Android Fused CardGroup-Style PC-Aligned Bubbles**:
   - Align outer corners with PC (`rounded-[20px]`, sharp `6.dp` top-right corner on User bubbles and sharp `6.dp` top-left corner on Assistant bubbles).
   - Multi-bubble Assistant Turns (e.g. `A1 → GOAL/SAME_RUN → A2 → A3`) fuse visually using Mio `CardGroup` tokens (`groupOuterCorner = 20.dp`, `groupInnerCorner = 4.dp` all 4 corners on middle segments, `groupItemSpacing = 2.dp` tight seam); consecutive human `User` messages stay individual `Solo` PC-aligned bubbles to preserve detached reading scroll stability.
   - Fold intra-turn `GOAL` / `SAME_RUN` event messages into the Turn's `ProcessExecutionSheet` timeline (eliminating floating mid-Turn cards), avoid card-in-card double-wrapping on `SummaryBlock`, and consolidate visible Turn-level `MessageActions` + `DeliverableBar` + `MessageStatsLine` cleanly at the Turn tail (while retaining per-message long-press actions on every bubble).
4. **Desktop Parity (Option 2A)**: Add pure $O(N)$ Turn-header grouping over `visibleItems` (suppressing duplicate intra-turn assistant headers and `Summary` headers, preserving `loadOlderWindow` top-row headers, keeping 0 historical `.parts` reads during live streaming) and add Desktop `EventTriggerCard` so `role === "User" && source !== "user"` never renders as a user bubble (and excluding event triggers from user-message navigation/scroll pinning).

## Progress
- [x] (2026-12-18 21:20) Prior-art audit (`prior-art-auditor` `bf5333b2`) completed with `CLEARED_WITH_MODIFICATIONS`.
- [x] (2026-12-18 21:24) User confirmed `1A`, `2A`, PC-aligned sharp corners, and CardGroup fused segmented bubbles.
- [x] (2026-12-18 21:45) Milestone 1: Authored ExecPlan and fixed Rust + JVM `ChatRole` / `ReceiptPlacement` / `source` parsing & write normalization + unit/DB tests.
- [x] (2026-12-18 22:08) Milestone 2: Implemented Android `ChatTurnPresentation` (+ `TurnPresentationCache`), `TurnProcessPill`, PC-aligned fused bubble shapes, Turn-aggregated `ProcessExecutionSheet`, retired `ProcessTriggerRow` + `LiveExecutionPill`, and updated/added 564 chat tests.
- [x] (2026-12-18 22:11) Milestone 3: Implemented Desktop `turnGrouping.ts` (zero historical `.parts` reads during streaming) + `EventTriggerCard.tsx` + `useTimelineScroll.ts` event exclusion + Vitest tests.
- [x] (2026-12-18 22:15) Milestone 4: Rebuilt Release `mio-server-rs.exe` + 16KB Release Android `libmio_ffi.so`, regenerated `mioModel.generated.ts`, and passed all deterministic gates (Rust + JVM + Android + Desktop + Python 5/5 & 15/15).
- [x] (2026-12-18 22:31) Milestone 5: Independent `ruthless-reviewer` (`939ecfe1`) completed 3 rounds and issued strict `PASS` (0 P0/P1/P2; cleaned unused `chat_process_done_thinking_events` string).
- [x] (2026-12-18 22:42) Milestone 6: Built Release APK (`mio-release-20261218-22-31.apk`), installed on `ZSOVCETOU8RGSO69`, visually verified both repaired existing sessions (uppercase `"USER"` right-aligned + `重试` restored + header-right `TurnProcessPill` + M3 1.5 sheet) and isolated 3-bubble fused Turn (`First 6/20/4/4 → Middle 4/4/4/4 → Last 4/4/20/20`, `2dp` seam, folded `GOAL`/`SAME_RUN` in-place expansion), restored original device DB cleanly, updated `docs/guides/pitfalls.md`, and archived ExecPlan.

## Surprises & Discoveries
- Observation: Existing phone QA sessions had uppercase `"USER"` in SQLite `messages.role`, which `ChatRole::parse_db` silently converted to `Assistant`, triggering `hasUserMessage = false` → `isGreeting = true` → hiding `AppIcons.Chat_Retry` (`重试`) on every bubble.
  Evidence: `core-rs/crates/mio-model/src/chat.rs`, `feature/chat/.../MessageListItems.kt`, `MessageActions.kt`, and real-device verification screenshot `qa_turn_1_existing.png` proving `"USER"` now renders right-aligned with `[复制] [重新生成] [听]` restored.
- Observation: Fusing consecutive human `User` messages broke `BackgroundBubbleResumeTest` by shrinking detached history enough to auto-reattach `FollowState`.
  Evidence: Keeping human `User` messages as individual `Solo` bubbles with PC-aligned `20dp / topEnd=6dp` sharp corners restored `BackgroundBubbleResumeTest` cleanly while Assistant multi-bubble Turns fuse via Mio `CardGroup` (`20dp/4dp/2dp`).
- Observation: Computing Desktop `computeDesktopTurnMeta` across all `visibleItems` during live streaming caused 5 historical `.parts` reads in `chatScrollPerf.test.tsx`.
  Evidence: Split into `persistedTurnScan` (persisted slice only) + $O(1)$ `computeDesktopTurnStep` for `liveReply`, verified with an `Object.defineProperty` `.parts` getter spy asserting `0` historical reads in `desktop/tests/turnGrouping.test.tsx`.
- Observation: Round 2 `ruthless-reviewer` caught a `[P1]` where a Deliverable-only Turn head followed by prose (`[u1, a1(Deliverable), a2(Text)]`) early-returned before rendering the Turn header because `MessageBubble` checked `deliverables.isEmpty()` even when `turn != null`.
  Evidence: Scoped the early-return guard to standalone `turn == null` calls so `turn.renderRow` is authoritative, and locked both `[u1, a1_deliv, a2_text]` and solo `[u1, a3_solo_deliv]` with Compose UI assertions in `ChatTurnPresentationAndFusedBubbleTest`.

## Decision Log
- Decision: Pure $O(N)$ Turn grouping derived strictly over the rendered message slice (NOT persisted in SQLite), accelerated on Android via `TurnPresentationCache` splitting at the last hard turn boundary.
  Rationale: `prior-art-auditor` (`bf5333b2`) `APPROVED` + Round 2 `ruthless-reviewer` 60Hz optimization — immune to deletion, regeneration, pagination windowing, and mid-stream Steer persistence (`A1 → U2(user) → A2`), with zero historical recomputation during streaming.
  Date: 2026-12-18
- Decision: Pre-prose streaming renders Turn Header immediately (surging avatar + live-pulsing header-right `TurnProcessPill`, zero empty bubble shell) and retires floating bottom `LiveExecutionPill` and in-bubble `ProcessTriggerRow`.
  Rationale: User selected `1A`; eliminates pill teleporting from bottom to top when prose starts and keeps a single spatial anchor for Turn process inspection.
  Date: 2026-12-18
- Decision: Intra-turn `GOAL` / `SUBAGENT(SAME_RUN)` / `JOB(SAME_RUN)` events fold into the Turn's `ProcessExecutionSheet` timeline as expandable `EventMarker` entries when inside an Assistant Turn, instead of wedging a standalone card between fused bubbles.
  Rationale: Directly fulfills user's "一个头像下面出现了太多的卡片，需要进行融合" while preserving 100% inspectability (zero data loss) and falling back to standalone `EventTriggerCard` if orphaned or Turn-starting (`SCHEDULE`/`EXTERNAL`/`MEMORY`/`NEW_RUN`).
  Date: 2026-12-18
- Decision: `Summary` messages suppress assistant header AND render `SummaryBlock` directly without outer `ViewportClampedGlassSurface`.
  Rationale: `prior-art-auditor` mandatory fix (`Summary` is a system compaction boundary, not an assistant reply) + eliminates card-in-card nesting.
  Date: 2026-12-18
- Decision: Keep human `User` messages as individual `Solo` bubbles (do NOT fuse consecutive human user messages); fuse multi-bubble Assistant Turns with Mio `CardGroup` tokens (`20dp/4dp/2dp`).
  Rationale: Preserves per-message user actions and `BackgroundBubbleResumeTest` scroll invariants while delivering seamless fused Assistant Turn stacks.
  Date: 2026-12-18

## Outcomes & Retrospective
- **All gates & suites 100% green**:
  - Rust: `cargo test --workspace` + `cargo clippy --workspace --all-targets -- -D warnings` (0 warnings), Release `mio-server-rs.exe` and 16KB Release Android `libmio_ffi.so` (`13.72 MB`, `0x4000` aligned) rebuilt.
  - JVM/Android: `:feature:chat:testDebugUnitTest` (564/564), `:core:repository:test`, `:core:kernel:test`, `:core:remote:test`, `lineGate`, `agentBoundaryGate`, `architectureBoundaryGate`, `popoverGate`, `:app:lintVitalRelease` (0 warnings), `:app:assembleRelease` (`mio-release-20261218-22-31.apk`).
  - Desktop: `pnpm.cmd check` (21/21 arch gates, DOM a11y, 40/40 Vitest files) + `pnpm.cmd build`.
  - Repo total gates: `python tools/check_docs_and_contracts.py` (5/5 green, 300/300 DTO & 279/279 routes) + `python tools/test_gates.py` (15/15 OK).
- **Independent Review**: `ruthless-reviewer` (`939ecfe1`) issued strict **Round 3 `PASS`** (0 P0/P1/P2) after closing all Round 1 (8 P1 + 9 P2) and Round 2 (1 P1 + 7 P2) findings plus the P3 dead-string cleanup.
- **Live Device Verification (`ZSOVCETOU8RGSO69`, PEFM00)**:
  - Repaired existing uppercase-`"USER"` sessions immediately rendered right-aligned User bubbles (`6dp` top-right corner) + single Assistant Turn header with right-side `思考 2.3s · 2工具 >` pill + pure content bubble (`6dp` top-left corner) + `[复制] [重新生成] [听]` restored + crisp M3 1.5 `ProcessExecutionSheet`.
  - Isolated 3-bubble fused Turn session verified 1 Avatar + right-side `流程 · 5步 >` pill + 3 fused bubbles (`6/20/4/4` → `4/4/4/4` → `4/4/20/20`, `2dp` seam, zero mid-Turn floating event cards, consolidated tail action row) + Turn-aggregated sheet showing `已思考 1.6 秒 · 2 个工具 · 续跑 2 步` with live in-place expansion of the folded `目标续跑` row. Original user DB restored losslessly and `/data/local/tmp` cleaned.
- **Pitfalls Guardrailed**: Merged the full causal family into `docs/guides/pitfalls.md` (§12).
