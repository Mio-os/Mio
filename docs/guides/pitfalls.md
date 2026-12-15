# 踩坑与同类防呆手册（Pitfalls & Failure Patterns）

> **状态**：CANONICAL · **最后核对**：2026-12-16 · **覆盖范围**：全仓（Rust / JVM / Android / Desktop）

本手册按**错因家族**归档 Mio 真实踩过的缺陷及同源变体，是 [标准开发与质量工程手册](engineering-standards.md) 的活体防呆账本。

> [!IMPORTANT]
> **默认自动登记铁律（严禁反问用户）**：
> 1. 凡在开发、排查或复核中抓到真实 Bug 或编码坏模式，**一律默认自动闭环**：修根因 → 扫全仓同类 → 补反例测试/门禁 → **自动合并登记进本手册对应分类**，严禁停下来询问用户“要不要登记 / 要不要加门禁”。
> 2. **反膨胀纪律**：按错因家族合并记录，不写重复流水账；已完全升级为编译期硬约束或自动门禁的条目只留精简索引与锚点，保证开工前 30 秒可扫完目标分类。

---

## 1. 外部 LLM 协议隐性规矩

- **软着陆删空 `tools` 致 Claude HTTP 400 且击穿 KV-Cache**
  - **同类变体**：任何回合中途动态删减/重排 `tools` 定义、修改前缀系统提示、双核步数返回口径不一致（Rust `limit + 1` vs JVM `limit`）。
  - **硬禁令**：禁止调工具时**必须保留原 `tools` 列表不变**，改用协议级 `tool_choice` 禁调（Claude `{"type":"none"}`、OpenAI `"none"`、Gemini `toolConfig.functionCallingConfig.mode = "NONE"`）；双核软着陆统一返回 `steps = limit`。
  - **机械锁点**：[mio-llm/src/lib.rs](../../core-rs/crates/mio-llm/src/lib.rs) · [SoftLandingToolChoiceTest.kt](../../core/network/src/test/java/com/mine/mio/core/network/chat/SoftLandingToolChoiceTest.kt) · [loop_runner.rs](../../core-rs/crates/mio-agent/src/loop_runner.rs)

---

## 2. LLM 脏入参四件套（省略 / `null` / `0` 与空串 / 未知幻觉字段）

- **可选数字传 `0` 被 `.clamp(1, N)` 强夹为 `1`（`tail_chars = 0` 变只读末尾 1 字符）**
  - **同类变体**：模型把“不启用该可选项”填成 `0`、负数或 `""`，而非省略字段；同构解析散落多处只修 1 处漏 5 处。
  - **硬禁令**：禁止各工具手写 `arg_usize(...).map(|v| v.clamp(1, ...))`；统一调用唯一解析原语 `opt_positive_usize()`（`<= 0` 一律视为 `None`）。
  - **机械锁点**：[registry.rs](../../core-rs/crates/mio-tools/src/registry.rs) · [tool_spills.rs](../../core-rs/crates/mio-kernel/src/tool_spills.rs) · [ToolOutputSpillStore.kt](../../core/tools/src/main/java/com/mine/mio/core/tools/ToolOutputSpillStore.kt)

- **强类型入参结构体漏 `deny_unknown_fields` 或把可选字段写成非 `Option` 拒掉显式 `null`**
  - **同类变体**：模型在严格 JSON Schema 下给可选字段显式传 `null`（如 `"reveal": null`），或编造 `timeout`/`headless` 等幻觉字段被静默忽略成假参数。
  - **硬禁令**：工具入参结构体必加 `#[serde(deny_unknown_fields)]`，所有可选字段必须用 `Option<T>`，解析失败须返回带合法参数列表的可执行提示，并必过「LLM 脏入参四件套」测试。
  - **机械锁点**：[shell_tools.rs](../../core-rs/crates/mio-tools/src/shell_tools.rs) · [browser_tools.rs](../../core-rs/crates/mio-tools/src/browser_tools.rs) · [agent_tools.rs](../../core-rs/crates/mio-kernel/src/agent_tools.rs) · [tool_dirty_args_contract.rs](../../core-rs/crates/mio-kernel/tests/tool_dirty_args_contract.rs)

---

## 3. 跨端 / 双核状态、Schema 与流式防死等

- **JVM 清空绑定写 `{"presetId": null}` 拖死严格解码 + 旧库 `NOT NULL` 列约束漂移**
  - **同类变体**：跨核共享 SQLite 任意可空列/默认值不一致（如 `agent_config.baseline_json`）、新增配置字段漏加默认值。
  - **硬禁令**：Rust 读 `agent_config` 必剥离 `Value::Null`；任何 Schema 变更必写幂等无损迁移并同步更新黄金列契约。
  - **机械锁点**：[sqlite_columns_golden.json](../specs/sqlite_columns_golden.json) · [schema_golden_and_pbt.rs](../../core-rs/crates/mio-db/tests/schema_golden_and_pbt.rs) · [DualCoreSqlitePingPongTest.kt](../../core/database/src/jvmTest/kotlin/com/mine/mio/core/database/DualCoreSqlitePingPongTest.kt)

- **Android `ViewModel` 裸 `combine(...)` 遇 501/404/403 永久卡死冷白骨架屏**
  - **同类变体**：`RemoteCachedFlow` 吞错停在 `Unloaded`、列表顺手拉头像遇 403 拖垮整表、多条辅助 Repository 流串联 `combine` 任意 1 条无首帧。
  - **硬禁令**：`loaded = false` 页面的每条辅助 Repository 流必须自带 `.onStart` / `.catch` / resilient 兜底；禁止无 `.onFailure` 的 `runCatching.onSuccess` 与空 `catch {}`。
  - **机械锁点**：[hygiene_gate.py](../../tools/hygiene_gate.py)（`H1`/`H2`/`H4`）· [RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt)

---

## 4. 资源生命周期、并发槽位与共享单例误关

- **先占并发槽 / Worktree，中间 `?` 提前返回导致槽位永久泄漏**
  - **同类变体**：任何“先登记运行态 → 中途异步调用可能 `Err` → 尾部释放”的手工成对逻辑（子代理并发槽、Worktree 租约、自动化活跃锁）。
  - **硬禁令**：禁止靠人手在每个 `Err` 分支记着调 `rollback`；一律使用 Rust RAII Guard（`Drop` 自动回滚，成功移交后显式 `.disarm()`），让编译器保证永不泄漏。
  - **机械锁点**：[subagent.rs](../../core-rs/crates/mio-kernel/src/subagent.rs) · [kernel_subagent_ops.rs](../../core-rs/crates/mio-kernel/src/kernel_subagent_ops.rs)

- **单测 `@AfterAll` 误关全局共享单例（如 `RemoteHttpClient.defaultClient()` 线程池）拖死同 JVM 后续测试**
  - **同类变体**：测试清理时 `shutdown()` 共享连接池/Dispatcher/全局状态。
  - **硬禁令**：对共享 `OkHttpClient` 单例仅允许 `connectionPool.evictAll()`，严禁调用 `dispatcher.executorService.shutdown()`。
  - **机械锁点**：[RustServerWireContractTest.kt](../../core/remote/src/test/java/com/mine/mio/core/remote/RustServerWireContractTest.kt)

---

## 5. 门禁与构建脚本防“安慰剂化”

- **门禁注释写了拦截项但代码漏写 / 扫描目录漏 `platforms/` / 整文件搜关键词被绕过**
  - **同类变体**：只验“当前仓库跑通绿灯”，从未喂入“故意写坏的样本”验证门禁真能红灯拦截；增量缓存（`*.tsbuildinfo`）误入版本库；文件静默憋到 798 行撞硬墙才被迫拆分。
  - **硬禁令**：凡新增或修改 `tools/*.py` 门禁规则，**必须同步在 `tools/test_gates.py` 补正例（绿灯）+ 反例（必红）自测**；`pre-commit` 封禁 `*.tsbuildinfo` 并对超 85% 行数阈值的文件提前亮黄灯提醒。
  - **机械锁点**：[test_gates.py](../../tools/test_gates.py) · [pre_commit_check.py](../../tools/pre_commit_check.py) · [hygiene_gate.py](../../tools/hygiene_gate.py)

---

## 6. Windows / Android 平台物理差异

- **Windows 不可达本地端口 `connect` 默认等 ~2s（循环 50 次变 107s 假死）+ 丢弃子进程 `stderr`**
  - **同类变体**：不查 `child.try_wait()` 盲等已秒退子进程；访问 `127.0.0.1` 未加 `.no_proxy()` 被本机代理劫持；生产代码写 `.stderr(Stdio::null())` 吞掉崩溃日志。
  - **硬禁令**：本地探活必设墙上时钟总超时 + 短单次超时 + `.no_proxy()` + 每轮查 `try_wait()`；`core-rs/{crates,platforms}/` 生产代码禁止无 `// best-effort:` 的 `.stderr(Stdio::null())`。
  - **机械锁点**：[hygiene_gate.py](../../tools/hygiene_gate.py)（`H3`）· [cdp_browser.rs](../../core-rs/platforms/desktop/src/cdp_browser.rs) · [cdp_guard.rs](../../core-rs/platforms/desktop/src/cdp_guard.rs)

- **Windows `TerminateProcess` 后 `-wal/-shm` 句柄释放延迟触发 `SQLITE_IOERR_TRUNCATE (1546)` 与 `@TempDir` 删除失败**
  - **同类变体**：照搬 Linux “`kill` 完立即可开/可删 SQLite 文件”的假设；打便携包或 Android `.so` 误打入过期旧二进制或丢 16KB ELF 对齐。
  - **硬禁令**：Windows 测试停服后须 `destroyForcibly().waitFor()` + 等待句柄解锁 + 单连接 `wal_checkpoint(TRUNCATE)` 恢复；改 Rust 生产代码交付前必重编最新 `mio-server-rs` 与 16KB 对齐 Release `libmio_ffi.so`。
  - **机械锁点**：[DualCoreSqlitePingPongTest.kt](../../core/database/src/jvmTest/kotlin/com/mine/mio/core/database/DualCoreSqlitePingPongTest.kt) · [build-android-so.ps1](../../core-rs/scripts/build-android-so.ps1) · [build-portable.ps1](../../desktop/scripts/build-portable.ps1)

---

## 7. 跨宿主桥协议与工具暴露层防呆

- **跨宿主桥漏关键分发字段（`op: "act"`）+ 双世界割裂 + 截屏误挂外部交付卡**
  - **同类变体**：桥接 Mock 测试未断言完整协议头致真机 100% 静默丢包超时；公共工具壳绕过宿主原生隔离世界/`MotionEvent` 退化为不可信 JS 事件或撞 16KB `eval_js` 截断；`browser_open` 吞错降级掩盖 `load_failed`；只读截图工具误调 `ToolResult::with_deliverable` 把过程截图暴露为聊天底部交付文件卡；Android 误把 `std::env::temp_dir()`（`/data/local/tmp`）当可写缓存目录。
  - **硬禁令**：桥接协议组装收口单一纯函数（`buildAndroidActCommand`）并单测断言必带 `"op": "act"`；公共核通过 `BrowserBackend` 可选原生钩子直通宿主（严禁公共核写平台分支）；截图类工具优先复用宿主 `cacheDir`、**无论是否传 `save_path` 一律禁挂 `deliverable`**，仅通过 `with_model_images` 回填视觉模型。
  - **机械锁点**：[AndroidBrowserBridgeHelpers.kt](../../platform/android/rustcore/src/main/java/com/mine/mio/platform/rustcore/AndroidBrowserBridgeHelpers.kt) · [AndroidRustHostBridgeTest.kt](../../platform/android/rustcore/src/test/java/com/mine/mio/platform/rustcore/AndroidRustHostBridgeTest.kt) · [browser_and_workenv_contract.rs](../../core-rs/crates/mio-tools/tests/browser_and_workenv_contract.rs)

- **工作区检索/补丁工具 `.flatten()` 静默吞错谎报「未找到」+ 漏接跨 UID 特权桥**
  - **同类变体**：`workenv_files` 已接特权桥而 `workenv_grep`/`workenv_glob`/`workenv_apply_patch` 仍裸跑 `resolve_safe_path` + `std::fs`；`walker.build().flatten()` 把目录不存在或 `Permission denied` 静默吞成「未找到匹配内容」；Android FUSE/SELinux 下 Java `File.canWrite()` 返回 `true` 却拒建 `.tmp-*` 临时文件未捕获回退特权桥。
  - **硬禁令**：所有工作区文件/搜索/补丁工具统一走 `resolve_tool_path` + 非严格沙箱特权桥回退（严格沙箱严禁放行）；严禁遍历用 `.flatten()` 吞掉 `io::Error`，不可读/不存在必显式报错或附告警；JVM `PrivilegedFileOps.write` 本地写失败时在特权桥就绪下自动回退。
  - **机械锁点**：[search.rs](../../core-rs/crates/mio-tools/src/search.rs) · [patch_git.rs](../../core-rs/crates/mio-tools/src/patch_git.rs) · [PrivilegedFileBridge.kt](../../core/workenv/src/main/java/com/mine/mio/core/workenv/env/PrivilegedFileBridge.kt) · [browser_and_workenv_contract.rs](../../core-rs/crates/mio-tools/tests/browser_and_workenv_contract.rs)
