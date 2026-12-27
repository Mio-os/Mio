---
name: anti-faking-audit
description: >-
  Adversarial cross-file runtime truth and test-authenticity audit for Mio
  (Desktop/Tauri, Android/Compose, Rust core, and codegen). Use before declaring
  a multi-commit feature/performance batch complete, before cutting release
  packages, or whenever asked to deeply evaluate changes for no-op code,
  runtime illusions, or weak/faked tests ("深度评估", "检查有没有掺假").
---

# Anti-Faking Deep Audit

A green test run only proves existing assertions did not fail — it does NOT
prove features work in real runtime or that tests verify real behavior. This
skill enforces adversarial, cross-file runtime inspection alongside fresh,
non-cached verification.

## Step 1: Scope & Split Independent Read-Only Reviews

1. Resolve the full commit range (`git log --stat <base>..HEAD`) — never audit
   only the last commit in isolation when a feature spans multiple commits.
2. When changes span >1 platform or >15 files, dispatch separate read-only
   `research` reviewer subagents per track (e.g., Desktop/Tauri vs
   Android/Codegen vs `core-rs`) so each reviewer reads every touched file and
   its surrounding host callers in full.

## Step 2: Cross-File Runtime Truth Audit (Development)

Never judge a diff solely by its own lines. Trace every runtime claim across
the real host environment:

### Desktop / WebView2 / Tauri
- **Stacking & Compositor Occlusion**: Compare DOM overlay `z-index` against
  `desktop/src/designsystem/theme/layers.ts` (`Z_LAYER`) and real shells
  (`DesktopFolderFrame.tsx`, etc.). Verify overlays are not occluded behind
  opaque `z-10` stages and that `backdrop-filter` elements sit over painted
  pixels inside their Backdrop Root.
- **Timeout & Failure Certification**: Confirm aborted/timed-out initialization
  does not permanently persist completion stamps.
- **Vite vs Vitest Config Parity**: Check `define` macros (e.g.
  `__MIO_APP_VERSION__`) and plugins match between `desktop/vite.config.ts` and
  `desktop/vitest.config.ts`.
- **Tauri Process Lifecycle**: Check pre-spawned sidecars are reclaimed when
  unused (e.g., remote node), atomic temp files include PID + sequence, and
  multi-instance launches do not trigger false crash-loop pruning.

### Android / Compose / Coil / Baseline Profiles
- **Default Theme & Real Draw Passes**: Trace shader/effect overlays through
  `EffectSettings` factory defaults (`mio_classic` -> `Grain`) and
  `SurfaceModifier.kt`. Do not equate `withFrameNanos` (pre-draw animation
  callback) or `graphicsLayer {}` property mutations with real
  `drawWithContent` draw passes.
- **Cache-Key Alignment**: Verify preheaters populate the exact `ImageLoader`,
  URI, size, scale, and precision queried by UI renderers.
- **Process & Multi-Reboot Lifecycle**: Cross-check `AndroidManifest.xml` for
  all services/receivers sharing the main process (headless wakes must not
  leave `boot_in_progress` stuck or decode UI bitmaps). Trace full multi-crash
  + hotfix upgrade trajectories (`crash #1 -> #2 -> #3 -> upgrade APK`), and
  avoid repeated main-thread `SharedPreferences.commit()` or recursive
  directory deletes on startup.
- **Benchmarks / UI Automator**: Reject nullable silent no-ops
  (`findObject(...)?.click()`); require `checkNotNull` assertions and honest
  journey naming matching what is actually exercised.

## Step 3: File-by-File Test Authenticity Audit

Audit every added or modified test file against four red flags:
1. **Tautological helper tests**: Testing a 1-line boolean formula while leaving
   real orchestration (`MainActivity`, `MioApp`, Compose overlay) untested.
2. **Bypassed production entrypoints**: Calling internal helpers with fake
   lambdas instead of invoking the public production entrypoint against real
   dependencies (e.g., real Coil `ImageLoader` + `SvgDecoder`, real
   `SharedPreferencesBootstrapStore`).
3. **Environment blindness**: Relying on jsdom for stacking/compositing claims,
   or plain JVM tests when the repository already provides Robolectric
   `@GraphicsMode(GraphicsMode.Mode.NATIVE)` (SDK 36).
4. **Mutation blindness**: Assertions like `!== "-1"` or non-null checks that
   stay green even when the real production bug is present.

## Step 4: Fresh Non-Cached Verification

Run full fresh commands and record exact pass/fail counts (never trust Gradle
`UP-TO-DATE` for test execution claims):
- `python tools/check_docs_and_contracts.py`
- `cd desktop; pnpm.cmd check; pnpm.cmd build`
- `cd desktop/src-tauri; cargo test; cargo clippy --all-targets -- -D warnings`
- `.\gradlew.bat :app:testDebugUnitTest --rerun :client:designsystem:testDebugUnitTest --rerun :app:baselineprofile:compileNonMinifiedReleaseKotlin lineGate architectureBoundaryGate popoverGate dimensGate styleSocketGate`

## Output Format

Report findings clearly separated into:
1. **Genuine Engineering vs. No-Op / Faked Parts** (Development & Testing)
2. **Issues by Severity** (Critical / Important / Minor) with exact `file:line`
3. **File-by-File Test Quality Matrix** (what each test proves vs. misses)
4. **Fresh Verification Evidence** (exact commands, exit codes, and test counts)
