# ExecPlan: Extreme Android Compose Markdown Virtualization & Off-Thread Pre-Layout (Scheme A — Prior-Art Audited)

## Purpose / Big Picture
Eliminate severe main-thread CPU composition/layout spikes on older Android devices (OPPO PEFM00, Helio P35 / PowerVR GE8320, 720×1600 @ 60Hz) when scrolling massive 3–10 screen Markdown messages containing wide GFM tables, syntax-highlighted code blocks, LaTeX math, deeply nested lists/blockquotes, and rich inline links — while **strictly preserving Mio's whole-bubble single `LazyColumn` item integrity** (continuous glass backdrop, borders, zero visual seams, full selection & TalkBack accessibility).

## Progress
- [x] (2026-12-18 23:20) Real-device 3-tier baseline captured on OPPO PEFM00 (`ZSOVCETOU8RGSO69`, Release APK `mio-release-20261218-22-31.apk`).
- [x] (2026-12-18 23:41) `prior-art-auditor` (`bed6ddd9`) audit completed (`CLEARED_WITH_MODIFICATIONS`: dropped `CompositingStrategy.Offscreen`, deferred manual `createPausedPrecomposition`, uncovered live `rememberTextMeasurer(128)` `SieveCache` data race + stripped TalkBack links + hardcoded LTR).
- [x] (2026-12-19 00:18) Milestone 1: Builder (`b763a9b8`) implemented audited Changes 1–5 cleanly across `client/contentui` & `feature/chat` + comprehensive positive/negative unit & Robolectric `@GraphicsMode(NATIVE)` tests.
- [x] (2026-12-19 00:42) Milestone 2 & 3: Independent `ruthless-reviewer` (`14b01615`) caught 7 P1 + 3 P2 + 1 P3 findings in Round 1 (Lookahead height-cache bypass, per-glyph link hit-testing, `@Immutable ProseRun`, `MarkdownTable` async race/UI-thread invalidation, streaming metrics bypass, batcher non-text list edge cases, prewarmer cache-key parity & dedup); all 11 fixed and verified **`PASS`** in Round 2 (`782/782` tests + all Gradle & Python repo gates green).
- [x] (2026-12-19 00:49) Milestone 4: Built Release APK (`mio-release-20261219-00-43.apk`), installed on `ZSOVCETOU8RGSO69`, ran identical 3-tier hardware `gfxinfo framestats` benchmark (`Before vs After`) + visual screenshot verification + lossless DB restore.
- [x] (2026-12-19 00:52) Milestone 5: Merged causal pitfalls into `docs/guides/pitfalls.md` (§12), archived ExecPlan to `docs/exec-plans/completed/`, verified all gates, and committed locally on `main` (no `git push`).

## Outcomes & Retrospective

### Real-Device Hardware `Before vs After` (OPPO PEFM00 — MediaTek Helio P35 / PowerVR GE8320, 720×1600 @ 60Hz, Release APK)
- **Suite 2A — 44-Block Boundary Torture Markdown (Cold Entry + Fling, 3 wide 6×8 GFM tables + 3 code blocks + 3 LaTeX matrices + 4-level lists + 3-level quotes)**:
  - System Histogram `p99`: `750 ms` → **`73 ms` (-90.3%)**
  - Janky Frame Rate: `39.31%` → **`23.61%` (-40.0%)**
  - `PROFILEDATA` Total `P50 / P90 / P99 / Max`: `15.31 / 26.79 / 117.47 / 124.47 ms` → **`9.95 / 14.75 / 41.54 / 45.76 ms`** (`P90 -44.9%`, `Max -63.2%`)
  - CPU (`UI+Layout+Draw`) `Max`: `111.19 ms` → **`34.92 ms` (-68.6%)**
  - GPU (`GPU+Swap`) `Max`: `16.10 ms` → **`9.92 ms` (-38.4%)**
  - Jank Buckets: `>16.67ms`: `47/120` → **`7/120` (-85.1%)**; `>50ms`: `6/120` → **`0/120` (-100%)**
- **Suite 2B — 44-Block Boundary Torture Markdown (Warm Steady-State Fling)**:
  - System `p99`: `73 ms` → **`36 ms` (-50.7%)**
  - `PROFILEDATA` `P90 / P95`: `17.82 / 42.94 ms` → **`15.73 / 24.86 ms`** (`P95 -42.1%`)
  - Jank Buckets: `>16.67ms`: `17/120` → **`9/120`**; `>33.33ms`: `8/120` → **`2/120` (-75.0%)**
- **Suite 3A — 150+ Block Hell Torture Markdown (Cold Penetrate + Fast Fling, 11 sections of wide tables / code / LaTeX / deep nesting)**:
  - System Histogram `p99`: `150 ms` → **`65 ms` (-56.7%)**
  - `PROFILEDATA` Total `P50 / P90 / P99 / Max`: `16.11 / 38.91 / 133.76 / 139.41 ms` → **`12.06 / 21.20 / 39.61 / 40.68 ms`** (`P99 -70.4%`, `Max -70.8%`)
  - CPU (`UI+Layout+Draw`) `Max`: `128.66 ms` → **`32.60 ms` (-74.7%)**
  - Jank Buckets: `>16.67ms`: `47/120` → **`14/120` (-70.2%)**; `>33.33ms`: `12/120` → **`4/120` (-66.7%)**; `>50ms`: **`10/120` → `0/120` (-100%)**
- **Suite 3B — 150+ Block Hell Torture Markdown (Warm Steady-State Fling)**:
  - System Janky Rate: `22.57%` → **`8.39%` (-62.8%)**; System `p90 / p99`: `22 / 61 ms` → **`15 / 38 ms`**
  - CPU (`UI+Layout+Draw`) `P90`: `9.20 ms` → **`6.53 ms` (-29.0%)**
  - Jank Buckets: `>16.67ms`: `27/120` → **`12/120` (-55.6%)**; `>50ms`: **`0/120`**
- **Suite 1 — 5.73MB Historic Real Backup `a4876d90` (230 parts / 203K chars) Non-Regression**:
  - Cold `P99`: `54.07 ms` → **`39.60 ms` (-26.8%)**, `>50ms`: `2/120` → **`0/120`**
  - Warm Janky Rate: `11.58%` → **`10.71%`**, Sys `p90`: `17 ms` → **`16 ms`**, `PROFILEDATA P99`: `33.25 ms` → **`28.69 ms`**, `>33.33ms`: `1/120` → **`0/120`**
- **GPU Budget Across All 3 Suites**: `Max = 9.9–12.9 ms` (`≤ 16ms`, zero offscreen texture regressions).

### Verification Summary
- Android/JVM: `:client:contentui:testDebugUnitTest` (215/215) + `:feature:chat:testDebugUnitTest` (567/567) = **782/782 PASS**; `lineGate`, `agentBoundaryGate`, `architectureBoundaryGate`, `popoverGate`, `:app:lintVitalRelease`, `:app:assembleRelease` PASS.
- Repo Total Gates: `python tools/check_docs_and_contracts.py` (5/5 green) & `python tools/test_gates.py` (15/15 OK).
- Independent Review: `ruthless-reviewer` (`14b01615`) Round 2 **`PASS`** (0 P0/P1/P2).
- Visual QA (`ZSOVCETOU8RGSO69`): Confirmed sharp 3-level nested blockquotes with inline quadratic math, Rust/Diff/Kotlin syntax highlighting, 6×8 GFM tables, block LaTeX matrices, clickable links, and A2UI cards with zero visual seams or blank flashes. Original phone DB restored cleanly.
