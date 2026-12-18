# ExecPlan: Chat Scroll & Message Node Performance (Prior-Art Approved)

## Purpose / Big Picture
Eliminate scroll jank on 1.5–3 screen plain-text + thinking + tools assistant messages across both Android Jetpack Compose and Desktop/Web DOM while preserving Mio's core UX invariants (forward chat list, whole-bubble item integrity without splitting a message across multiple LazyColumn items, zero truncation/"Read More" walls, full text selection & accessibility).

## Progress
- [x] (2026-12-18 12:20) Real-device Android `gfxinfo` + Desktop Chromium CDP baseline captured.
- [x] (2026-12-18 12:35) External Prior-Art Audit completed across all 12 items (2 rejected/converted, 3 upgraded to official primitives, 7 industry-standard approved).
- [x] (2026-12-18 12:42) `prior-art-auditor` specialist agent permanently installed in `dev-harness` v1.1.0.
- [x] (2026-12-18 13:25) Android Compose (Slice A) & Desktop DOM (Slice B) implemented in parallel.
- [x] (2026-12-18 13:41) Desktop Round-2 `ruthless-reviewer` verdict: **PASS** (0 P0 / 0 P1 / 0 P2 / 0 P3).
- [x] (2026-12-18 14:09) Android Round-3 `ruthless-reviewer` verdict: **PASS** (0 P0 / 0 P1).
- [x] (2026-12-18 14:13) Final Release APK (`mio-release-20261218-14-09.apk`) installed on `ZSOVCETOU8RGSO69` and real-device `gfxinfo` + Desktop Chromium CDP Before/After verified.
- [x] (2026-12-18 14:15) Causal pitfalls archived into `docs/guides/pitfalls.md` Section 12 and all repo-wide gates passed.

## Surprises & Discoveries
- Observation: `gradle/libs.versions.toml` already pins `composeBom = "2026.11.01"` (Compose 1.10+ with `PausableComposition` enabled by default), yet `LazyLayoutCacheWindow(2.0f, 2.0f)` was 3–7× above Google's recommended `0.7f/0.3f`, and `SettledProseRunContent` performed all 18–35 paragraph measurements inside one synchronous `measure()` pass.
- Observation: Desktop `content-visibility: auto` on variable-height chat bubbles causes Chromium scroll-anchoring rubber-banding; rejected during Prior-Art Audit and replaced with `contain: layout style`.
- Observation: Ruthless review + live profiling caught two critical subtle bugs before shipping: (a) `SettledProseRun` mutating `MutableIntState` inside `onGloballyPositioned` caused 1-frame blank flashes and Snapshot churn (fixed via `DrawModifierNode + GlobalPositionAwareModifierNode`), and (b) toggling `position: static -> relative` inside `.mio-message-row:hover` spiked Chromium `LayoutCount` from `5` to `36` (fixed by placing `position: relative` statically on `.mio-message-row`).
- Observation: Giant `PreBlurredImage` bubbles (`> 16,384px`) must keep `measurables[0]` placed at `0×0` when off-screen so Compose continues delivering `onGloballyPositioned` upon viewport re-entry.

## Decision Log
- Decision: `[REJECTED -> REPLACED]` Never apply `content-visibility: auto` to Desktop chat rows; use `position: relative; contain: layout style;` only. (2026-12-18)
- Decision: `[INNOVATION WITH GUARDRAILS]` Keep whole-bubble LazyColumn item integrity on Android while chunking `SettledProseRun` into 5-paragraph slices with LRU-reused `TextMeasurer`, background pre-warming, and draw-phase `SettledProseViewportCullNode` synchronous culling. Guarded by `@GraphicsMode(NATIVE)` pixel tests and live hardware `gfxinfo`. (2026-12-18)
- Decision: `[UPGRADE]` Desktop scroll anchor persistence uses `ScrollAnchorTracker` (native `scrollend` + 220ms safety timer + `useLayoutEffect` ownership guard). (2026-12-18)
- Decision: `[UPGRADE]` Android `LazyLayoutCacheWindow` tuned to official Compose 1.10+ baseline (`0.7f / 0.3f`) with streaming-aware `contentType` (`"assistant_rich"`). (2026-12-18)
- Decision: `[UPGRADE]` Android `StaticPreBlurredGlassSurface`: flat `Box` for `PassthroughTint`; isolated `PreBlurredBackdropDrawNode` for `PreBlurredImage`; pre-baked 128×128 W3C Softlight tile drawn with `BlendMode.SrcOver` for `SurfaceFill.Grain`; single screen-wide `movableContentOf` hoisted to `NativeMessageSelection`. (2026-12-18)

## Outcomes & Retrospective

### Real-Device Hardware & Live Chromium Before vs After
- **Android Real Device (`ZSOVCETOU8RGSO69`, 720×1600 @ 60Hz, Release APK, 2-screen plain text + thinking + 4 tools)**:
  - Steady-state 120-frame `PROFILEDATA` (`Total ms`):
    - P90: `15.23 ms` → **`11.67 ms` (-23.4%)**
    - P95: `16.42 ms` → **`14.19 ms` (-13.6%)**
    - P99: `42.03 ms` → **`15.79 ms` (-62.4%)**
    - Max: `44.56 ms` → **`16.05 ms` (-64.0%, 0/120 frames > 16.67ms)**
  - `UI + Layout + Draw`:
    - P90: `7.69 ms` → **`5.37 ms` (-30.2%)**
    - P99: `32.30 ms` → **`9.07 ms` (-71.9%)**
    - Max: `38.37 ms` → **`9.40 ms` (-75.5%)**
  - `GPU + Swap`:
    - P90: `7.65 ms` → **`5.90 ms` (-22.9%)**
    - P99: `9.26 ms` → **`6.45 ms` (-30.3%)**
    - Max: `9.31 ms` → **`6.50 ms` (-30.2%)**
  - Full-run `gfxinfo` 99th percentile (including cold entry swipe #1): `61 ms` → **`31 ms` (-49.2%)**; `Frame deadline missed` rate: `9/362 (2.49%)` → **`8/724 (1.10%)`**.
- **Desktop Chromium (40 messages including 2 two-screen bubbles, 48 wheel ticks)**:
  - Active `mask-image` containers: `5–6` → **`0`**
  - Active `box-shadow` elements: `208–214` → **`86–87` (-59%)**
  - Message rows with `contain: layout style`: `0` → **`40`** (`content-visibility: auto = 0`)
  - Scroll `ScriptDuration`: `39.5 ms` → **`22.6–26.0 ms` (-34% to -43%)**
  - Severe `>33ms` frames: `1` (`maxMs = 33.4ms`) → **`0` (`maxMs = 16.8ms`)**
  - Scroll-time DOM node churn: `+298 / +1,806` → **`0 / +6`**

### Verification Summary
- Android: `893/893` unit tests PASS (`contentui` 191 + `designsystem` 157 + `chat` 545), `lineGate` PASS, `architectureBoundaryGate` PASS, `popoverGate` PASS, `:app:assembleRelease` PASS.
- Desktop: `254/254` Vitest tests PASS, `21/21` Desktop architecture gates PASS, `155/155` DOM/a11y audit PASS, `pnpm build` PASS.
- Repo-Wide: `docGate` + `contractGate` + `fullSurfaceGate` + `astGate` + `hygieneGate` + `test_gates.py (15/15)` PASS.
- Independent Reviews: Desktop Round-2 `PASS` (0 P0/P1/P2/P3); Android Round-3 `PASS` (0 P0/P1).
