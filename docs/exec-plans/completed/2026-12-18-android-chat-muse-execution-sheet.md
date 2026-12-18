# ExecPlan: Android Chat UI Structure Redesign (Muse / Gemini Execution Sheet) + Global `DESIGN.md`

## Purpose / Big Picture
Decouple Thinking & Tool Execution details from Android main chat bubbles into a dedicated Material 3 1.5 execution bottom sheet (`ProcessExecutionSheet`) + floating live execution pill (`LiveExecutionPill`), leaving the Android chat feed clean, height-stable, and prose-first (Muse / Gemini Agent mobile paradigm). Desktop/Web UI remained 100% untouched. In parallel, established a concise global visual & tactile design contract (`DESIGN.md`, strictly zero page-specific layout structures) backed by reusable `:client:designsystem` primitives (`Modifier.pressScale`, `LocalReducedMotion`).

## Progress
- [x] (2026-12-18 16:40) Product preferences locked (strict doc boundary; Pure Muse/Gemini live pill before first body token; unified top trigger row including interleaved turns).
- [x] (2026-12-18 16:46) `prior-art-auditor` live cloud audit completed (`CLEARED_WITH_MODIFICATIONS`: 1 REJECTED, 6 UPGRADED, 2 INNOVATION guardrails, 2 APPROVED).
- [x] (2026-12-18 16:50) Global `DESIGN.md` created at repo root (83 lines, zero page structure) and linked cleanly from `docs/guides/ui-rules.md`.
- [x] (2026-12-18 16:55) Slice 1 (`:client:designsystem`): `Modifier.pressScale` (`ModifierNodeElement` + `DrawModifierNode`) & `LocalReducedMotion` (live `ContentObserver` + `ValueAnimator.areAnimatorsEnabled()`) implemented and verified with `@GraphicsMode(NATIVE)` canvas matrix + live observer tests.
- [x] (2026-12-18 17:23) Slice 2 (`:feature:chat`): `TopStageAnchor` `-1` sentinel fix, exhaustive `hasVisibleAssistantBody`, `AssistantProcessModel`, `ProcessTriggerRow`, `LiveExecutionPill`, M3 1.5 `ProcessExecutionSheet`, clean `BubbleParts`/`MessageBubble`, and `ProcessFoldRow.kt` deletion completed.
- [x] (2026-12-18 17:46) Round-2 `ruthless-reviewer` verdict: **PASS** (0 P0 / 0 P1 / 0 P2; all 5 Round-1 P1s and 4 P2/P3s verified fixed).
- [x] (2026-12-18 17:52) Release APK (`mio-release-20261218-17-45.apk`) installed on `ZSOVCETOU8RGSO69`, visually inspected across clean bubble / 50% half sheet / 95% expanded sheet, and hardware `gfxinfo` verified.

## Surprises & Discoveries
- Prior-Art Audit caught M3 1.5 deprecation of `rememberModalBottomSheetState` (upgraded to `rememberBottomSheetState` with native 50%→95% detent), banned nested `ModalBottomSheet`, upgraded press-scale from conditional `graphicsLayer` to `DrawModifierNode`, and caught a latent `TopStageAnchor.kt:227` `0`-height sentinel bug.
- Round-1 Ruthless Review caught 5 real production edge cases before shipping: tool-echo `Image` / receipt-less failed media tool breaking Pure Muse mode, `AgentRetry` / compaction status swallowed when `LiveExecutionPill` suppressed `TailGeneratingIndicator`, lazy new-chat session adoption (`null -> realSessionId`) & cold restore prematurely closing `ProcessExecutionSheet`, `PressScaleNode` staying shrunk at `0.97f` across `LazyColumn` detach/reattach, and `LiveExecutionPill` double-clip / Z-order overlap with overlays.

## Outcomes & Retrospective

### Real-Device Hardware & Visual Verification (`ZSOVCETOU8RGSO69`, 720×1600 @ 60Hz, `mio-release-20261218-17-45.apk`)
- **Visual Inspection (Real Hardware Screenshots)**:
  - Clean assistant bubble: top hairline single-line `ProcessTriggerRow` (`已思考 2.3 秒 · 2 个工具 >`) with zero card-in-card and crisp prose below.
  - M3 1.5 `ProcessExecutionSheet`: smooth 50% half-expanded and 95% fullscreen detents, edge-to-edge bottom surface behind gesture bar, flat hairline chronological timeline with 48dp touch targets and inline accordion expansion (zero nested sheet).
- **Real-Device Hardware `gfxinfo` Progression (2-screen plain text + thinking + tools)**:
  - Steady-state 120-frame `PROFILEDATA` (`Total ms`): `44.56 ms` (original) → `16.05 ms` (perf wave) → **`14.45 ms` (Muse UI redesign, -67.6% vs original; `0/120` frames > 16.67ms, P90 `10.65 ms`, P99 `14.40 ms`)**.
  - `UI + Layout + Draw`: `38.37 ms` → `9.40 ms` → **`9.12 ms` (-76.2%, P90 `5.01 ms`, P99 `8.09 ms`)**.
  - `GPU + Swap`: `9.31 ms` → `6.50 ms` → **`6.10 ms` (-34.5%, P90 `5.31 ms`, P99 `5.93 ms`)**.
  - Full-run 99th percentile (including cold entry): `61 ms` → `31 ms` → **`26 ms` (-57.4%)**, `Missed Vsync: 0`, `Frame deadline missed: 7/641 (1.09%)`.

### Verification Ledger
- Android: `559/559` `:feature:chat` unit tests PASS + `:client:designsystem` tests PASS (`DesignMotionPrimitivesTest` 4/4 `@GraphicsMode(NATIVE)`) + `:app:compileDebugKotlin` + `:feature:chat:compileDebugAndroidTestKotlin` + `:app:assembleRelease` (`Lint found no errors or warnings`) + `lineGate` + `architectureBoundaryGate` + `popoverGate`.
- Repo-Wide: `docGate` + `contractGate` + `fullSurfaceGate` + `astGate` + `hygieneGate` + `test_gates.py (15/15)` PASS.
- Desktop/Web (`desktop/**`) and Rust (`core-rs/**`): 100% untouched.
- Independent Review: Round-2 `ruthless-reviewer` verdict = **`PASS`** (0 P0 / 0 P1 / 0 P2).
