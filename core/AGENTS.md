# core/AGENTS.md — JVM 先锋无头核规约

> 本目录承载与 Rust 真核 100% 同协议互通的 JVM 无头核（`core:model` / `core:domain` / `core:database` / `core:network` / `core:tools` / `core:workenv` / `core:plugin` / `core:remote` / `core:server` 等）。

## 验证命令（改完必跑）

```powershell
./gradlew :core:model:test :core:network:test :core:plugin:test :core:workenv:test :core:remote:test :server:compileKotlin
./gradlew lineGate architectureBoundaryGate
python tools/ast_gate.py
python tools/full_contract_coverage_gate.py
```

## 硬红线

1. **公共核零平台分支**：`core/*` 严禁出现 `osName == "Android"`、`os.name.startsWith("Windows")` 或 `/data/local/tmp`、`Android/data` 等 OS 硬编码；宿主机差异一律声明为插槽（如 `WorkEnvPlatformBehavior`）由 `platform/<os>/*` 注入。
2. **与 Rust 真核字节级互通**：
   - `core:model` 与 `core:server-api` 的 DTO / 路由须与 Rust `mio-model` / `mio-server` 在 `docs/specs/full_surface_registry.json` 与 `contracts.json` 中 100% 对齐；
   - `core:database` 五库 schema 变更必写幂等 `Migration` + 迁移单测，并同步 `docs/specs/sqlite_columns_golden.json`，严禁静默清库；
   - `core:remote` 必须通过零 Mock `RustServerWireContractTest` 真二进制互测，且测试清理严禁调用全局 `OkHttpClient` 的 `dispatcher.executorService.shutdown()`。
3. **反静默吞错与安全边界**：严禁空 `catch {}` 与缺 `.onFailure` 的 `runCatching { ... }.onSuccess { ... }`（AST 门禁直接拦死）；加密失败必须失败关闭；URL/正则/插件风险判定统一复用单一权威原语（`HttpUrlValidation` / `RegexEngine` / `PluginRiskClassifier`）。
4. **复杂度与行数门禁**：生产 `.kt` ≤ **600 行**（400 行提醒），测试 ≤ 800 行；控制流嵌套深度受 Kotlin AST 门禁锁死，禁止 6 层以上嵌套金字塔。
5. **Android API 兼容**：`core/*` 代码在 Android API 26+ 真机直接运行，严禁调用 Java 11+ / API 34+ 专有 API（如 `java.nio.file.Path.of`，统一用 `Paths.get`）。
