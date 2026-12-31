# Android 第三方随包资产、二进制溯源与维护红线（THIRD_PARTY_NOTICES）

本文件统一登记 `android/` 下全部随包第三方二进制、WebView 本地资产、页面脚本与 vendored 源码的来源、许可证、实测 SHA-256 校验值与维护升级红线（新增或替换任何第三方随包件必须同任务更新本台账）。

---

## 1. 随包第三方资产与二进制加密台账（SHA-256 全量核验）

| 模块路径 | 版本与来源 | 许可证 | 字节数 | SHA-256（磁盘实测） |
|---|---|---|---|---|
| `android/platform/container/src/main/jniLibs/arm64-v8a/librg.so` | ripgrep `16.0.0`（`aarch64-unknown-linux-musl` + pcre2/NEON，GitHub Release） | MIT / Unlicense | `4,371,944` | `f2d163ba909715818890c754b4faef6cff0d67025b503577a4700f8177b8dc12` |
| `android/platform/container/src/main/jniLibs/arm64-v8a/libproot_exec.so` | proot `5.1.107.92`（Termux 自包含构建，仅依系统 `libc`/`liblog`） | **GPL-2.0-or-later**（全文见 `android/platform/container/LICENSES/GPL-2.0.txt`） | `267,752` | `06c4b8d620c960e2ae873786e81dc04d797b5af47967819b5ec4cbb7635590c9` |
| `android/platform/container/src/main/jniLibs/arm64-v8a/libproot_loader.so` | proot `5.1.107.92` 静态加载器（经 `PROOT_LOADER` 绝对路径定位） | **GPL-2.0-or-later** | `18,136` | `44ef39c1e1a18c09f6e4c4b5d6f8bba82d30596598bd155ec162d05c5122ff04` |
| `android/platform/tools/src/main/resources/turndown.js` | `turndown@7.2.5`（官方 npm `package/dist/turndown.js`，源码未改） | MIT | `26,879` | `f46330e27d6009ecc3b001237e735cf58293772d2a465436a61de6f536b59a81` |
| `android/feature/chat/src/main/assets/richcontent/vendor/tailwind-3.4.16.js` | Tailwind Play CDN JIT `3.4.16`（`cdn.tailwindcss.com/3.4.16`） | MIT | `451,131` | `3f81aa7f6ecdb1acc14c202e513dfee00b6c7703cd81ce1be25bf5215a92e8cb` |
| `android/feature/chat/src/main/assets/richcontent/vendor/js-yaml-4.3.2.min.js` | `js-yaml@4.3.2`（官方 npm `package/dist/js-yaml.min.js`） | MIT | `43,644` | `32391560601990bb6e0daabd8106a35a6a539de088532413931a70a4cb4f4769` |
| `android/feature/chat/src/main/assets/richcontent/vendor/css/font-awesome-4.7.0.min.css` | `font-awesome@4.7.0` CSS | MIT | `31,000` | `799aeb25cc0373fdee0e1b1db7ad6c2f6a0e058dfadaa3379689f583213190bd` |
| `android/feature/chat/src/main/assets/richcontent/vendor/fonts/fontawesome-webfont.woff2` | `font-awesome@4.7.0` Webfont | **SIL OFL 1.1**（保留文件头版权） | `77,160` | `2adefcbc041e7d18fcf2d417879dc5a09997aa64d675b7a3c4b6ce33da13f3fe` |
| `android/feature/chat/src/main/assets/richcontent/mermaid.min.js` | `mermaid@11.17.2`（官方 npm `package/dist/mermaid.min.js`） | MIT | `3,572,661` | `581ed7d74bd9048d0e3a91363927d72ef22942d7722546b27f7cc29e35390eb8` |

## 2. Vendored 源码与直接传递依赖

- **JetBrains Markdown（vendored）**：`android/client/renderengine/src/main/java/org/intellij/markdown/`，取自 Maven Central `org.jetbrains:markdown-jvm:0.7.18` sources JAR（对应上游提交 `c9d0b18441b9fe27e1eaddcb138b41f17e4be7de`，Apache License 2.0 全文见 [LICENSE](client/renderengine/LICENSE)）。sources JAR SHA-256 = `b10abb1daf5b2dd3ff1a419afd1713707ba0b5de2bc356a4b3066fa0f880269b`，同提交归档 SHA-256 = `9e9f98edd0185644caf12057e0de7e0694242cfbbddbdd9be2da8b5a5c8388a7`。本地修改处均标注 `[Mio patch]` / `[Mio vendored]`（详述见 [client/renderengine/README.md](client/renderengine/README.md)）。
- **huarangmeng/latex（直接依赖不 vendor）**：Maven Central `io.github.huarangmeng:latex-renderer:1.5.5`（MIT；**禁用** `0.0.1` 占位伞包 `io.github.huarangmeng:latex`），隔离于 [LatexEngine.kt](client/renderengine/src/main/java/com/mine/mio/core/renderengine/latex/LatexEngine.kt)。
- **`:client:highlight`（零外部源码）**：2026-10-05 已全量移除原 highlight.js vendored 树并替换为自研词法扫描器（故不附外部 LICENSE，详见 [client/highlight/README.md](client/highlight/README.md)）。

## 3. 维护、升级与安全红线（高危工程经验，升级前必读）

### 3.1 PRoot 与容器二进制边界（`:platform:container`）
- **严禁盲目升级 `proot` 至 `5.1.107.96+`**：Termux `5.1.107.96` 起改为非自包含构建，动态依赖 `libtalloc.so.2` 与 `libandroid-shmem.so`（真机裸跑 `CANNOT LINK EXECUTABLE`），且带版本后缀 `.so.2` 违反 Android `jniLibs/arm64-v8a/lib*.so` 随包打包规约；当前锁定自包含 **`5.1.107.92`**（仅依赖系统 `libc`/`liblog`）。
- **必设 `PROOT_TMP_DIR`**：该构建内嵌 Termux 默认路径 `/data/data/com.termux/files/usr/tmp/`，运行时必须注入 `PROOT_TMP_DIR` 指向应用自有临时目录，否则触发路径规范化告警。
- **App-UID vs ADB-Shell Seccomp 盲区**：`adb shell` 域不受 Android `untrusted_app` + zygote seccomp 约束（“adb 绿 ≠ 应用内绿”）；任何随包原生二进制更新必须在真实 App-UID 语境（如插桩探针）下复测 `--version` 与裸 `ptrace` 硬门。
- **已退役随包件与单 ABI 决策**：已移除 `libbusybox.so`（AArch32 32 位兼容风险，Alpine 容器自带原生 64 位 busybox）、`libjq.so`（glibc 静态件在 App-UID 裸 exec 必撞 seccomp，容器内按需 `apk add jq`）与 `jniLibs/x86_64/`（仅留 `arm64-v8a`）。
- **缺席安全降级**：`librg.so` 缺失时 `CapabilityProbe` 自动回退 Kotlin 搜索引擎；`proot` 缺失时 `shell(target="container")` 返回可读错误提示，文件工具照常工作不崩溃。
- **Alpine Rootfs 与自定义未校验容器口径**：
  - Alpine `3.24.4`（`aarch64` `alpine-minirootfs-3.24.4-aarch64.tar.gz`，`4,029,843` B，SHA-256 `4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de`）运行期按需下载、不随 APK 分发；镜像源 failover 顺序为 `dl-cdn.alpinelinux.org` → 阿里云 → 中科大 → **TUNA（末位，因实测返回 403 且拒带 UA range-GET）**；下载链严格硬验 SHA-256，校验不符自动换源不放宽哈希。
  - 用户通过 `containers/containers.json` 添加自定义 URL 容器时，SHA-256 可选；未填时标记 `RootfsMeta.verified=false` 并在界面标红警示——**非官方分发物的内容安全与 ABI 正确性由用户自负**，审批闸门照常兜底。

### 3.2 WebView 离线资产与页面脚本边界（`:feature:chat` / `:platform:tools`）
- **缓存键版本强耦合**：Tailwind 必须锁版本 `3.4.16`（无版本 Play CDN 会漂移）；替换 `vendor/` 任一离线资产时必须同步递增 `RichContentAssetMap.VENDOR_VERSION`（进快照缓存键，换代自动作废旧快照）；更新 `mermaid.min.js` 时同步更新 `RichContentHost.MERMAID_RENDERER_VERSION`。
- **Google Fonts 刻意不本地化**：实测需 `108` 个分片共 `1.4 MB`（仅中文字体 ZCOOL 即占 `993 KB`），故刻意不打入 APK，请求回落系统字并由 `RichContentAssetMap.isKnownUnmapped` 记录诊断日志（不静默假装成功）。
- **`turndown.js` 零修改策略**：`WebGrabTextPipeline.loadTurndown()` 从 classpath 读入并由 `AtomicReference` 缓存；加载失败仅令 `format=markdown` 报可读错误，`html`/`text` 档不受影响；升级采取整文件替换并更新本台账 SHA-256。
