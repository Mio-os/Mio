# Mio 资源 / 构建 / 运维规范（权威详版）

> 本文件 = 静态资源规则 + 构建签名 + 外来源码行数门豁免的**唯一权威详版**（原根 CLAUDE.md §4 + §8 + §9 拆出，2026-09-22）。
> 文档规矩（FILETREE 镜像范围 / design 区列举档位 / 条目写体 / 例外清单、ChangeLogs 条目格式、待办与功能档案规则）的唯一权威源 = `design/claude/docs-rules.md`；本文件 §3 只留同步触发纪律。
> 根 `CLAUDE.md` 只留铁律摘要；放资源 / 图标 / 品牌 logo / 改构建 / 新增删除移动文件前先读本文件。

---

## 1. 静态资源规则（资源不能乱放）

### 1.1 资源进 `res/`（app 为主，designsystem 模块自有例外）

```
app/src/main/res/
├── drawable/            # 图标 / 背景 / 分割线 / 选择器
├── mipmap-anydpi-v26/   # 只放启动图标（launcher），别的都不放这
├── values/              # strings / themes / colors（仅启动期必须的极少量）
├── raw/                 # 运行时原始资源（prism.js 等）
├── xml/                 # XML 配置
└── font/                # 字体文件（.ttf）

client/designsystem/src/main/res/   # 模块自有资源（designsystem 内聚，禁上提到 app res）
├── drawable-nodpi/      # 运行时平铺纹理（bg_noise_soft.png 噪点颗粒，无密度缩放语义）
└── font/                # 模块消费字体（jetbrains_mono.ttf）
```

**归属判据**（2026-10-18 表面风格立规，先例 res/font 与 assets/icons）：资源**只被 designsystem 自己消费** → 住模块 res（就近内聚、禁复制进 app）；被两个以上模块或 app 消费 → 上提 app res 前先过两次法则。其它 feature/core 模块**不得**自开 res 目录。

### 1.2 drawable 命名前缀（强制）

| 前缀 | 用途 | 例子 |
|------|------|------|
| `ic_` | 图标 | `ic_add.xml` |
| `bg_` | 背景/形状/渐变 | `bg_card.xml` |
| `divider_` | 分割线 | `divider_top_bar.xml` |
| `selector_` | 状态选择器 | `selector_btn_primary.xml` |
| `img_` | 位图 | `img_avatar_placeholder.png` |

### 1.3 三条铁律

1. 启动图标**只进 mipmap**，不进 drawable。
2. 设计草稿/SVG 源文件（未被代码引用）→ 根目录 `design/`，**不进 res/**。品牌 logo 的成品 SVG 例外，见 §1.4。
3. 颜色/字体/尺寸主要在 `client/designsystem/theme/` 的 Kotlin 文件里定义，`app` 的 `values/` 只留启动必须的极少量。

### 1.4 品牌 logo SVG（provider / 模型）—— assets 例外

> 品牌 logo（DeepSeek / OpenAI / Claude / Qwen …）与模型图标，是**运行时按 `file:///android_asset` 加载的成品 SVG 文件**，走 `client/designsystem/src/main/assets/icons/`，**不进 res/、不做成 ImageVector/drawable**。

- **目录**：`client/designsystem/src/main/assets/icons/{provider,model,tools}/`（按类别分子目录，解析只扫这三个；**根目录 `icons/` 下的历史遗留扁平文件不参与解析**）。一个品牌一个 base 文件；需要明暗两版时用 `slug-on-light.svg` / `slug-on-dark.svg`（也兼容 `-light` / `-dark`），**不是把同一张图复制到黑白两个目录**。
- **加载**：Coil 3（`MioApp` 装 `SvgDecoder.Factory()`，`AsyncImage` 解码），按 `提供商名/模型名 → 文件名` 走 `BrandIconResolver` 的匹配链（提供商：精确→别名，**无正则/无模糊**；模型：有序正则→精确→别名，剔 `/` 前缀真实名）。
- **着色（2026-09-24 落地，按\*\*文件内容\*\*自动分流，非文件名）**：
  - **剪影稿**（文件里只写 `currentColor`，或压根不写颜色 = 黑白灰单色）→ 运行时按**主题前景色 `onSurface`**着色（`ColorFilter` SrcIn，绘制期参数、不进 Coil 缓存键 → 明暗两态共用一份解码）。现存 18 个（`anthropic.svg` / `openai.svg` / `grok.svg` / `xai.svg` / `moonshot.svg` …）走这条，**暗色主题下不再黑成一团**。
  - **真彩稿**（文件里写死了品牌色）→ **原样固色**，一个像素不涂改。
  - 判据 = **文件自己的声明**（`SvgSilhouette.kt` 的 `isSilhouetteSvg`）：`-color` 后缀**已不参与任何渲染决策**（留存仅为可读性，新图标可留可去），`scanDir` 剥它只为归一 key。
  - **主题变体**：`slug-on-light.svg` / `slug-on-dark.svg`（也兼容 `-light`/`-dark`）表示“只给该背景用”；`BrandIcon` 按 `LocalDarkMode.current`（App 自身颜色模式，非系统 uiMode）选，变体优先、无变体回退 base。**无后缀 = 一份图两边通用**，不是“随便注入”：单色才按 `onSurface` 注入，真彩原样。典型：Kimi 两份都是“蓝点 + K”，只改 K 的明暗；DeepSeek 只有一份蓝色原图。
  - 判错方向不对称（漏着色 = 暗色看不见，错着色 = 品牌色不可逆抹掉），故边界一律保守：黑白双色画稿、渐变、认不出的颜色名全判真彩原样渲染；**写死品牌色的单色稿（如 `provider/ai21.svg` 的 `#F0529C`）绝不着色**。
  - 非品牌 logo 的「跟随主题」功能图标仍走自绘 ImageVector（`Color.Black` + `tint`，见 `design/claude/ui-rules.md` §3.6），两条线不混用。
- **新增图标须知**：丢进对应子目录即可，**无需登记任何表**；剪影稿一律写 `fill="currentColor"`（写死 `#000`/`#fff` 也能识别，但 `currentColor` 是作者本意）；画稿要**铺满 `viewBox`**（尺寸由调用方 `Modifier.size` + `ContentScale.Fit` 定，文件自带 `width/height` 不生效）；**同品牌 `x.svg` 与 `x-color.svg` 不可并存**（归一后同 key）；但 `x-on-light.svg` / `x-on-dark.svg` **可以且应该并存**，表示明暗变体；同一主题变体不要重复（后者覆盖前者，顺序不可依赖）。
- **与 res/、design/ 的分界**：res/ 收编译期资源；`design/` 收**未被代码引用的外来素材/草稿**；品牌 logo 的**成品 SVG**（被运行时引用）→ `assets/icons/`。
- **文件树例外**：`assets/icons/` 下品牌 logo 存量以目录为准（官方全彩/黑白 SVG；provider/model 两子目录），文件名自描述，**不逐一写进 `FILETREE.md`**；查某品牌有无 / 叫什么文件名，**直接看 `assets/icons/` 目录本身**。⚠ **只准住 `provider` / `model` / `tools` 三个子目录**——`BrandIconResolver` 只扫这三目录（`BrandIconType.dir`）、只从这三目录开文件，根目录散件永不被读 = 纯 APK 死重量（2026-10-07 已清 477 个）。

### 1.5 原生可执行二进制（jniLibs 伪装封装，2026-10-04 WorkEnv M1 立规）

> 背景：Android 10+ W^X——app 数据区不可 exec，**唯一可执行落点 = `applicationInfo.nativeLibraryDir`**；因此第三方静态/自包含二进制（ripgrep / proot 等）必须伪装成 `.so` 随包解压。

1. **位置与命名**：二进制只住所属平台适配模块的 `src/main/jniLibs/<abi>/`（WorkEnv = `platform/android/workenv-android/src/main/jniLibs/arm64-v8a/`，**单 ABI**——x86_64 原生 Android 真机已绝迹，只保留 arm64-v8a），且强制 `lib*.so` 命名（AGP 只打包 `lib` 前缀 `.so`；如 `librg.so`）。不进 res/、不进 assets/（assets 不解压也不可 exec）。
2. **执行路径唯一**：运行时只从 `applicationInfo.nativeLibraryDir` 取执行件；禁止复制到 filesDir 再 exec（W^X 拒绝）。定位逻辑收口模块内（WorkEnv = `probe/BinaryLocator.kt`），不散落。
3. **构建强制项**：宿主 `app/build.gradle.kts` 必须 `packaging { jniLibs { useLegacyPackaging = true } }`——AGP 默认（false）把 `.so` 直接 page-align 读自 APK、**不解压**，伪装二进制将不可 exec。改动此配置 = 触碰本条款，须过脑。
4. **登记义务**：新增/替换任何二进制，**同任务**登记所属模块 `NOTICE.md`（WorkEnv = `core/workenv/NOTICE.md`）：来源 URL/构建方式、许可证、sha256、ABI、真机验证记录。无登记 = 违规。
5. **许可证知情**：随包二进制的许可证义务由 NOTICE.md 承载（proot GPL-2.0-or-later = 已知知情项，许可证全文随包 `LICENSES/GPL-2.0.txt`）；引入新 Copyleft 二进制前先在方案档案记知情项。

---

## 2. 构建与签名

- **本地开发，git = 纯本地仓库**（2026-10-05 用户拍板，取代旧「不使用 git」）：
  - **不建远端、不推远端**；回滚能力 = `git restore`（单文件工作区级）/ `git checkout <提交>`（整树穿越）/ `git bisect`（回归二分定位）。
  - **每任务收尾同任务一提交**（改码/改文档/改树与 commit 同任务闭环）；提交信息中文要点式，与 ChangeLogs 条目同任务呼应。
  - **忽略清单**：仓库根 `.gitignore` 唯一一份——构建产物（`.gradle` / `.kotlin` / `.cxx` / `build` / `target` / `desktop/dist` / `desktop/src-tauri/gen`）、本机配置（`local.properties`）、运行产物（`out/`）、研究草稿依赖（`node_modules/`）、**取证草稿（`mining/` / `.tmp_probe/` / `.dsh-tmp/`——现场日志、探针输出、外部源码解包只留本机，结论与素材抄进方案/测试）**、**密钥（`keystore/` 绝不入库**——本地 git 与工作区同盘不增备份价值，入库反而埋「将来推远端即泄露」雷；密钥备份另走途）。
  - **字节保真**：仓库本地 `core.autocrlf = false`（工作区不被改写；golden 对拍/哈希校验类工具零扰动）。
  - `.git` 目录不进 FILETREE 镜像（工具基建，同 `.gradle` 口径）；`.gitignore` = 仓库根文件，进树。
- 签名密钥：`keystore/minechat-release.jks`，配置在同目录 `keystore/keystore.properties`。
  - `app/build.gradle.kts` 读 **`keystore/keystore.properties`**（`rootProject.file`，2026-09-23 纠正：旧文档误记「根目录」，放根目录不生效）给 release 签名；文件缺失则 fallback debug 签名。
  - 四个键名**全大写**：`STORE_FILE`（以项目根为基准）/ `STORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`；判据 = Properties 非空，即文件存在就启用，填错则 `:app:packageRelease` 失败。
- **Baseline Profile（冷启动 AOT，2026-09-21 落地，基建）**：
  - 随包种子规则 = `app/src/main/baseline-prof.txt`（手写通配 HSP 规则，AGP 原生合并：`mergeReleaseArtProfile` → `expandReleaseArtProfileWildcards` 按真实类展开通配 → R8 依 mapping 重写 → 打进 APK `assets/dexopt/baseline.prof`，无需任何插件）。
  - 真机生成器 = `app/baselineprofile/`（`com.android.test` + `androidx.baselineprofile` 插件）——**已激活**（settings 已 `include(":app:baselineprofile")` 且接线进 `:app` 依赖，产物并入 release 合并链）；真机 API 33+ 跑 `:app:baselineprofile:generateReleaseBaselineProfile`，产物与种子文件**取并集**回写；收益验证跑 `StartupBenchmarks`（CompilationMode.None vs Partial 对比）。
  - `baseline` build type（`app/build.gradle.kts`）继承 release。依赖库使用 release 变体。应用开启 profileable，关闭混淆和资源裁剪，使用 debug 签名，专供采集和基准任务使用，**不出包**。
- **jniLibs 伪装二进制（2026-10-04，WorkEnv M1）**：`app/build.gradle.kts` 的 `packaging { jniLibs { useLegacyPackaging = true } }` 是原生可执行二进制能跑的前提，条款详版 → **§1.5**。
- 包名统一 `com.mine.mio`；模块包前缀速查见 `design/claude/architecture.md` §10。

---

## 3. 文档同步触发纪律（权威详版 → docs-rules.md）

- **改核心实现必同步活文档**：触碰已落地的架构、协议、状态机或功能实现时，**同任务**修订 `design/docs/` 对应活文档（遇重大范式/选型变更时补记一份精简 ADR 至 `design/docs/adr/`）。
- **改模块结构必更新模块地图**：新增/删除/重命名 Gradle 模块或迁移核心入口时，**同任务**更新 `design/filetree/FILETREE.md`（不再逐文件手工同步）。
- **功能/阶段完工记当月日志**：每个功能、重构阶段或重要缺陷闭环完工后，在当月日志 `design/Logs/YYYY-MM.md` 顶部追加一条要点记录（不因细碎中间提交刷屏；纯问答/分析不记）。

---

## 4. 外来源码行数门豁免清单（唯一权威源；2026-09-27 MCU 条款经用户拍板）

> CLAUDE.md §5 与 `ui-rules.md` §行数只留一句结论 + 指向本节；豁免范围的增删**只改这里**。

### 4.1 豁免名册（行数门硬限不适用）

| 名册 | 路径 | 身份判据 |
|---|---|---|
| renderengine vendored | `client/renderengine/…/org/intellij/markdown/` | 保留上游原包名 |
| **MCU 色彩移植树** | `client/designsystem/src/main/java/com/mine/mio/core/designsystem/theme/color/`（整树 43 文件） | 每文件头带 Google LLC / Apache 2.0 版权块 = Google material-color-utilities Kotlin 移植，包名已改 `com.mine.mio.*`，其余保持上游原样 |

> ✎ 曾有「highlight vendored（`client/highlight/` 全模块）」条目：2026-10-05 vendored 树整棵删除、替换为自研引擎（历史见 `client/highlight/NOTICE.md` ②），该模块回归常规行数门约束，名册条目同步摘除。

### 4.2 MCU 树条款（2026-09-27 拍板）

- **不拆**。文件组织必须与上游 material-color-utilities **1:1 对应**——以后拉上游新版本时按文件整体 diff / 同步；拆小文件 = 上游同步成本爆炸。用户原话要旨：「不需要拆，以后方便去拉新的」。
- 现超生产硬门 600 行 4 件（ColorSpec2025 / ColorSpec2021 / ColorSpec2026 / HctSolver，另有 DynamicScheme 超 400 行提醒；全部合法，扫描器归 vendored 豁免桶，行数随上游同步漂移，以 `lineGate` 输出为准）。
- **改动纪律**：与 vendored 同款——原则上只读不改；确需改动在改动处带 `[Mio patch]` 标记（CLAUDE.md §3 同款约定），拉新版本时靠标记回收本地差异。
- **边界**：豁免只针对**行数门**；架构铁律照旧（该树属 `client:designsystem`，依赖方向、禁反向依赖等一切照 CLAUDE.md §3 执行）。

### 4.3 Rust 拆分原则

- 生产 `.rs` 600 提醒 / **800 硬门**（不含 `#[cfg(test)]`），测试 `.rs` **800 硬门**：跨多域必拆，单职责稳定文件可整留。
- ⚠ 判据教训：MCU 移植文件的**包名也是 `com.mine.mio.*`**，「按包名认自研」会误伤——认豁免看**本节名册 + 文件头版权块**，不看包名。

### 4.3 机械门（`./gradlew lineGate`）

- 判据 = 本节名册 + `ui-rules.md` §3.3，统计原始总行数、按源码目录区分生产与测试并**分两档如实处理**：
  - **硬门（超即构建失败，必须拆文件）**：生产 `.kt`（含 `XxxScreen.kt`）**600 行**；测试目录 `.kt` **800 行**（按 `src/test*`、`src/androidTest*` 及 `app/baselineprofile/` 源码目录识别，不以文件名判定）。
  - **软提醒（超出需审查，只告警不阻断）**：生产 `.kt` **400 行**、`XxxScreen.kt` **250 行**（同一 `*Screen.kt` 超 400 行时不重复告警）。单函数 / Composable **60 行** 同为审查提醒，需解析函数体、不做机械判定（保持任务零依赖可裸跑）。
- 扫描面 = `app/`、`server/`、`feature/`、`core/`、`client/`、`platform/` 代码区（跳过 `build/`、`.gradle/`；`design/` 不进编译面故不扫）。豁免只认 §4.1 名册（+ MCU 树文件头版权块判据），**不按包名判自研**。
- 跑法：改代码后自查 `./gradlew lineGate`；**不挂进 `check` 生命周期**（不拖慢日常构建）。软提醒告警清单用于尽早审查职责与可读性，不构成构建阻断。

---

## 5. 真机操作与执行分工（人机分工；2026-10-08 用户立为最高命令）

> CLAUDE.md §0 第 4 条只留结论，**唯一权威详版 = 本节**；此处增删只改本节。
> 真机装机规则见 §5.2（一条命令、不必询问）。

### 5.1 谁快谁上（总则与两个域）

**总则：谁快谁上。** 唯一判据 = **实际耗时**（含我的试错时间），不是「机器理论上能不能做」。

> **⚠ UI 域例外（2026-10-26，覆盖本节「机器优先域」中一切涉及界面的解释）**：**UI 一律归人工**——不驱动界面、不自行检查界面，详见 §9。

- **人工优先域（UI 点按类配置）**：导入预设 / 角色卡、绑四件套、选文件（SAF）、建库建表、填参数、逐级进页面——这类「一串点按 + 选择」的配置，人手工做比机器**快一个数量级**。
  我的输出 = **可执行的步骤清单 + 停在哪一步**（去哪一页、点哪个入口、选什么、停在哪），然后**停手等待**，不做任何自动化尝试、不做原理长文。
- **机器优先域**：抓线程 / CPU / 内存现场、日志与 ANR 取证、批量文件处理。需要用 UI 触发复现时，用户操作界面，开发助手同步采集数据。
- **禁令（写进规则是因为已付出时间代价）**：
  1. 为「自动化 UI 点按」去造工具或试注入手段（adb input 双击窗口、`sendevent`、定制 dex/`app_process` 注入器、装辅助 App、翻 accessibility 开关……）而让用户干等 —— **时间黑洞，明令禁止**；
  2. 反向错误同样禁止：机器一眼能做完的非 UI 工作（大规模取证、批量读写）由开发助手执行。
- **判据自检**：动手前先问一句「这一步人工几秒、我自动化几步？」——人工更短就**立刻交人工**，不许先试试再说。

### 5.2 真机装机：一律 `adb install -r`（2026-10-08 用户明令：直接照做，不必询问）

- **更新已装应用 = 一条命令**：`adb install -r <apk>`。同一包名**覆盖安装、数据保留**（不清库、不动 SD 数据），**不必先卸载、不必征求同意**，装完直接回报「已装机（数据保留）」。
- **只有失败才需要人工决策**：`INSTALL_FAILED_UPDATE_INCOMPATIBLE`（签名不一致）/ `INSTALL_FAILED_VERSION_DOWNGRADE`（降级）——这两种才要卸载，而**卸载必清数据 = 破坏性操作**，按 CLAUDE.md §0.1 **事前预告 + 事后回报**，绝不静默执行；签名不一致时先问「是否换用 debug/另一签名包」，不要擅自卸载。
- **UTP 装包偶发失败不是代码问题**：`connectedDebugAndroidTest` 出 `Failed to commit install session … Error: -99`（设备忙 / 前一轮刚跑完）时，**同一 APK `adb install -r -t <test-apk>` 手动装或直接重跑即绿**——先排除这一条再怀疑代码。
- **回报口径以设备为准**：装机后取 `adb shell dumpsys package com.mine.mio` 里的 `lastUpdateTime`（PowerShell：`… | Select-String lastUpdateTime`）作为「实际生效时间」，不凭构建时间推断。
- **⚠ 装机必须点名设备序列号**（2026-12-13 修订）：同时连着多台机时，**禁止裸跑 `adb install -r`**（会报 more than one device 或选中错机）。**主力验收机 = Android 16 的 `RMX3823`（`ca772abf`）**；**专用 Root 测试机 = Android 10 的 `PEFM00`（`ZSOVCETOU8RGSO69`，已 Root，可用于全量自动化/实机功能与底层虚拟屏/Rust `.so` 验证）**。每次装包前先 `adb devices -l` 核对，命令一律带 `-s <serial>`；装完回报里写明序列号与 Android 版本。
- **测试包自清理**：`connectedAndroidTest` 跑完 UTP 会自行卸载 `<模块>.test` 包，别把「测试包不在了」当异常。

## 6. 开发纪律：设计前查行业通例与两道止损线

### 6.0 设计前必查行业通例（Search Before Design，最高设计前置纪律）

> 立法背景：单人开发者 + AI 搭档模式下，闭门造车与 AI 幻觉容易导致维护错误的底层抽象（例如长期修补双轨时间线、局部打补丁式缓存）。行业内已有大厂团队多年踩坑后的成熟共识，必须先借力再动笔。

- **触发**：凡涉及**核心架构、状态机、同步协议、缓存与隔离、并发模型、存储结构或复杂 UI 交互机制**的新设计或重大重构。
- **动作**：**在出方案与写第一行代码之前，必须先上网调研行业成熟实践**（例如 Linear / Discord / Telegram / Slack / Anthropic / Google / OpenCode 等同类产品与官方文档），提炼核心范式、不变量与取舍代价，并与 Mio 现状对照后再拍板；重大选型结果沉淀至 `design/docs/adr/`。
- **禁止**：未经行业对标就凭直觉自创复杂状态机或双轨兜底机制。

### 6.1 三补丁线：补丁数 = 逻辑选型错误的信号

- **触发**：同一问题在同一模块上**连续第 3 个补丁**仍未根治（真机验证不通过）。
- **判定**：3 个补丁修不掉 ⇒ 不是实现细节错，是**机制本身不满足需求**（例如「动画节点各向异性」对「换版需首帧=终帧」；层叠修法只是把伪影挪到下一帧）。
- **动作**：宣布当前补丁序列**作废**；退回需求与根因数据重新选型——**换一条机制**，或重构所打补丁的小模块；数据仍解释不通时升维重构其上位模块（调用方/宿主层）。作废补丁能删则删，不留死代码。
- **禁止**：在作废序列上打第 4 个补丁；「这次肯定行」的直觉不构成理由；「补丁已有三层沉没成本」不构成理由。

### 6.2 三败上网线：连败 3 轮 = 本人知识边界已到

- **触发**：同一问题真机装机验证**连续 3 轮不通过**（用户仍报闪/卡/错）。
- **判定**：既有知识对该问题已不够用，**继续凭空推演 = 盲改**。
- **动作**：立即上网搜（业界通例、框架已知 issue、库文档；搜不到再扩关键词、换英文、查框架源码仓库）；搜到的解法**带引用写进权威文档**（本节或对应领域文档）再落地，不得口头消化完就忘。
- **已知通例速查（持续追加）**：图片换源闪 = **持旧图直到新图就绪**（`useOldImageOnUrlChange`，Compose/Coil/Flutter 各库内置同款）；列表条目内容替换的高度跳 = key 换代让全新节点首测即终值（Compose 官方「初值不补间」）；`animateContentSize` 收缩必有检测帧空尾、对「替换型收缩」禁用；**M3 `Slider(state = …)` 重载一旦传 `onValueChange` 就**不**自写 `state.value`（`dispatchRawDeltaInternal` 内部判空）⇒ 调用方不写回 = 滑条拖不动（2026-10-26 思考档位「无法左右滑动」根因）。
- **禁止**：第 4 轮仍不搜索；搜到一半嫌麻烦回头自己推。

### 6.3 事前审（动手写第一个补丁前过一遍）

1. 这问题**预判要几个补丁**？> 2 ⇒ 不走补丁路，直接按重构/换逻辑设计。
2. 问题是否**疑似业界已知**（图片换源、列表高度跳、IME 滚动、首帧布局竞态……）？是 ⇒ **先搜后写**。
3. 修法是否属于「**挪伪影**」（把闪挪到下一帧/另一个方向）而非「让多个高度源**同帧落位**」？层叠挪移类 = 天生补丁机，直接重构。
4. 复盘定罪是否**已拉曲线/帧序**？纯推理定罪 = 不得开工（真机取证文化）。

### 6.4 零冗余防线：逻辑自洽即可，禁止过度防范/兜底（2026-11-03 用户立规）

> 立法背景：语音 provider 审计——`ModelRepositoryImpl.upsert` 已有种类守卫（MODEL 提供商挂不进 TTS/ASR），审计却把「语音仓库 save() 会连带删 MODEL 下混入的 TTS/ASR 行」当问题报；用户裁定：**绕过正常写入路径是写的人自己的问题，下游不替他设防**。

- **唯一标准 = 逻辑自洽**：每个模块只对自己的契约负责——入参合法、内部一致、出口可读。契约成立 ⇒ 完工，不加戏。
- **守卫只设一道，设在入口**：链路上已有守卫（仓库 upsert 守卫、路由闸、schema 校验…）就到此为止；下游任何层**不得重复设防**——重复校验、二次兜底、对「不该出现的脏数据」的静默清洗，一律算过度防范。
- **不防「绕过正常路径」的场景**：直接写 DAO / 手改库 / 外部工具灌库属**写的人自己的问题**，后果自负；代码不为它多写一行。读到脏数据时该抛就抛（可读异常），**绝不静默吞掉或代为修复**。
- **禁做清单**：try-catch 包住不可能发生的分支再回退默认值；「以防万一」的 null 兜底掩盖上游 bug；为假想的未来调用方预留防御参数；防御只做一半还互相打架（读侧过滤、写侧不过滤之类——正确答案是两处都不做，让入口守卫背锅）。
- **判据自检**：写任何一段防御代码前问一句——「这是我的契约吗？上游守卫已经堵住了吗？」上游已堵 ⇒ 删掉不写。

Agent 产品授权的入口责任见 [architecture.md](architecture.md) §1.2。本节约束代码层重复防御。执行前核对等待期间可能变更的资源或授权，以及处理取消和实际 I/O 失败，属于执行契约。

### 6.5 流式与生命周期问题的测量与归因

- **先留能复现的对照。** 退后台和返回模拟实际的订阅停启。记录退场时 UI 已经看到什么、不可见期间收到什么、返回时任务的状态。流式问题保留原始文本、累计长度、chunk 相位和时间表。复放可用保存样本，回放与原任务分开执行。用户要求离线时，诊断构建禁用网络入口。
- **按假设选择测量点。** 缩字、首帧落位与回弹要记录第一个真正可见帧、自然尺寸、纵横缩放、锚线和读位。仅测量过但还未摆放的节点不计首个可见帧。卡顿至少记每个相关阶段的时间戳与耗时，按需要覆盖投影、解析、排版、父层或稳定块绘制、补滚和完成接替。
- **对照使变量可辨。** 核对实际采集版本与修订号。匹配会话阶段、文本、chunk 和跟随状态。归因时一次只切换要验证的机制，尽量保持设备、屏幕刷新率、输入、温度、充电和观测方式相同。保留不同条件的样本并注明差异。包的文件名和安装计划不能代替日志中的版本证据。
- **埋点要符合原来的调度与绘制契约。** 先选可区分问题的最小阶段观测。需要加逐块探针时保持其身份稳定，控制热路径开销。已有证据显示探针可能影响绘制时，用相同输入切换探针复核。报告中交代哪些开销来自诊断构建。
- **测试工具各有用途。** 纯状态机用已有 JVM 单测与协程虚拟时钟。Compose 测量、节点放置与重挂问题用组件测试或 Robolectric。实际刷新、绘制耗时和呈现取证使用设备帧数据。无设备时按已取得的证据记录结论。
- **使用匹配的时间口径。** 组件本地测试能证明帧序、缩放、布局和逻辑行为。测试帧数换算真机秒数时注明物理刷新率与换算条件。真机应用帧超截止按设备的 `FrameMetrics.DEADLINE` 计算，固定刷新间隔用于说明超时程度。实际呈现与连丢刷新使用设备提供的呈现轨迹，缺轨迹时保留这一结论为待验证。[Android FrameMetrics](https://developer.android.com/reference/android/view/FrameMetrics) · [Perfetto FrameTimeline](https://perfetto.dev/docs/data-sources/frametimeline)
- **对照需覆盖相关阶段。** 流式入场或恢复变更至少对比前台首个增量、后台积累后返回仍运行、返回前已完成和同一个块已可见时续写。有滚动影响时增加贴底、离底的对照。测试覆盖与结论对应，报告写明复现条件、失效前后的数据和仍需用户验证的观察。
- **材料与采样分开交付。** 本地原始语料、帧日志和诊断构建放既有忽略目录。版本标识、样本校验与复现入口跟随报告。真机操作与验收按 §5、§9 交给用户，报告注明本地复现、实机指标和用户验收各自的证据。

### 6.6 一病扫全局，根因上提底座（2026-11-27 用户立规）

> 立法背景：ComfyUI 编辑页「设置页输完字切画布 → 退后台重进后屏外输入框重弹键盘」实为公共页签底座 `SettingsTabsPager`（`HorizontalPager(beyondViewportPageCount = 1)`）切页未清焦点所致；此前 `ProviderDetailScreen` 曾单独贴过一行 `focusManager.clearFocus()`，却留下全仓另外 17+ 个同骨架页与 `HomeScreen` 继续带病。**修一处留一片 = 永远打地鼠。**

- **先判归属（叶子 vs 底座）**：定位到任何缺陷时，先判定它是「单页特例」还是「公共组件 / 骨架 / 协议的契约缺口」。只要属底座缺口，**一律上提修底座**，并清理个别叶子页此前打过的局部特例补丁（契合 §6.4 零冗余防线）。
- **一病扫全仓同类**：修补前用代码检索扫一遍全仓**同一模式 / 同一 API 用法**的兄弟调用点（如全部 `HorizontalPager`、全部同类手势/缓存键/生命周期宿主），把**确定同病**之处一次收清。
- **守住边界不跑偏**：扩散排查严格限定为**源码级、同根因**检索；不借机重构无关模块，亦严守 §9 UI 禁区（绝不打开真机逐页巡检）。

## 7. 外网访问通道：web 被沙箱 DNS 拦时走本机 class 代理（2026-10-16 用户立规；2026-10-31 修订端口与抓取器）

- **现象**：`web_fetch` 报 `URL hostname "..." resolves to a non-public IP address`（github.com / learn.microsoft.com / developer.android.com / pub.dev…被 Clash **fake-ip** 劫成内网解析）——`web_search` 不受影响，只有定点抓取受影响。
- **通道**：本机 Clash 混合口，**端口以系统代理设置为准**，不要背死值：
  读 `HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings` 的 `ProxyServer`
  （2026-10-31 实测 = **`127.0.0.1:7897`**，Clash Verge 默认；本文件旧文写的 `7890` 是 Clash for Windows 时代默认口，已过期）。
- **抓取器（2026-10-31 实测，关键）**：本沙箱里 `curl.exe` 打 https 必失败
  `schannel: AcquireCredentialsHandle failed: SEC_E_NO_CREDENTIALS`（沙箱拿不到 CAPI 凭证），
  `Invoke-WebRequest` 同款断连 ⇒ **不要在这上面反复试**。**可用路径 = 随附 Python 的 urllib**：
  ```python
  px = 'http://127.0.0.1:7897'
  op = urllib.request.build_opener(urllib.request.ProxyHandler({'http': px, 'https': px}))
  op.open(urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0 ...'}), timeout=25)
  ```
  拿到字节落 `%TEMP%\dshweb\`，再本地去标签（`<script|style>` 整段剔除 + `<[^>]+>` 换空格）+ 正则取关键词上下文
  —— 比 curl 稳，HTML 大页（developer.android.com 单页可达 4MB）也只取需要的段落。
- **纪律（用户原话「记住」）**：被拦**先自动改走此代理**，不必询问；代理也不通（端口没开/进程没起/目标仍拒）⇒ **停下报告用户**，不得换口盲扫或反复重试。
- **实测边界**：`github.com` HTML 200；`raw.githubusercontent.com` 的 README/API.md 可取；`api.github.com` 403（共享出口 IP 限额，非代理故障）；GitHub 仓库 HTML 是客户端渲染壳，星数等嵌入数据抠不到。
- **路由**：本规则已进 `CLAUDE.md §1` 路由表（「外网抓文档」行）——**新会话遇到 `web_fetch` 报非公网 IP，第一反应是本节，不是「抓不到」**。

## 8. 一次到位铁律：禁止拖拉（2026-10-26 用户立为最高命令；速览见 CLAUDE.md §0.0②）

> 立法背景：用户已多次下达「建配置层的表」这类**动作明确的指令**，我却反复汇报计划、请示确认，最终没落库——用户原话斥「说做了半天，连个表都没建」。**任务一经下达就是定案**，执行层的底线是「一次做完、一次汇报」，不是「分轮商量」。违规判据：用户需要第二次催同一件事。

### 8.1 「指令即授权」的四条判据

1. 用户带**动作动词**（建表 / 写页面 / 改 X / 跑 Y / 修 Z）⇒ 授权已成立，**不得再问「要我做吗」「现在开工吗」**，直接动手。
2. 参数缺失但**可推断或可实测** ⇒ 取合理默认、在汇报里写明依据与可回退点；**不得为空缺停下**。
3. 做法有多条路 ⇒ 自己选最优并说明理由；**不得把选型题甩回给用户**。
4. 唯一例外：破坏性数据操作（§0.1 要求的**前置预告**）、或确属人工更快的那一步（§5.1）。**预告 / 交人工之后就停手等，别边等边另开战场。**

### 8.2 一次到位的交付链（每个任务按序走完，不许跳步收工）

1. **读规则**：§1 路由命中即读对应 `design/claude/*.md`。
2. **一口气实现到可运行**：连表带 DAO 带 Repository 带接线一起落，不留半成品、不留 TODO、不留「下一刀」。
3. **机械验证**：编译 / 单测 / `lineGate`；触碰 UI 的真机装机（§5.2）。
4. **台账同步**：触碰已落地实现时同任务更新 `design/docs/` 活文档；模块增删迁移时更新 `design/filetree/FILETREE.md`；阶段/功能完工时在当月 `design/Logs/YYYY-MM.md` 顶部追加一条（重大选型补 ADR）。
5. **一次汇报**：做了什么 → 验证结果 → 破坏性范围（有则明说，无则写「无」）→ 还差什么（没有就写「无」）。
6. **本地提交**（git 纯本地，一任务一提交）。

### 8.3 明令禁止的拖拉形态（用户点名即违规，立即全量补完）

- **汇报代替执行**：「我先梳理一下方案 / 建议分几步」→ 先动手，方案顶多一句话。
- **分身式往返**：同一决策问第二遍（上轮答案已明确时）即违规。
- **半成品交付**：只写接口不建表、只写 Screen 不接线、只改模型不改 DAO——**用户视角等于没做**。
- **进度停顿**：「正在编译，稍等」然后收尾不发 —— 编译 / 构建 / 装机是背景工序，等完必须继续往下走。
- **长任务自我中断**：多步任务做两步就总结；正确做法是执行到底，或点名硬阻塞。

### 8.4 收工前 30 秒自检

1. 用户这条指令要的**最硬那件产物**（新表 / 新页面 / 新接口 / 可装 APK / 规则条文）在文件里真的存在吗？不存在 = 没做完，禁止收工。
2. 活文档同步检查完成了吗（改核心实现同步 `docs/`，改模块同步 `FILETREE.md`，阶段完工记当月 `Logs/YYYY-MM.md`）？
3. 最后一条消息里还有「打算 / 接下来可以 / 下一步」这类未完句吗？有就继续做，别发。

## 9. UI 禁区：UI 一律由用户亲自经手（2026-10-26 用户立为最高命令；速览见 CLAUDE.md §0.0①）

> 立法背景：用户明令「**禁止动用 UI，禁止自己检查 UI，UI 全部交给用户**；所有 UI 问题让用户自己检查，**禁止自己一个页一个页去翻**」。本节约束开发助手对测试环境和设备的操作。App 内 Agent 的产品能力与授权见 [architecture.md](architecture.md) §1。开发与验收中的 UI 操作均由用户执行。非 UI 的机器活（编译 / 单测 / 装机 / 日志 / 批量文件）不受影响。

### 9.1 硬禁清单（违反即违规作业）

1. **禁止驱动 UI**：`adb shell input tap/swipe/text/keyevent`、`sendevent`、dex/`app_process` 注入器、无障碍服务、桌面鼠标自动化、模拟器内脚本、逐页截图巡检——**全部禁止**，不得以「试一下能不能点」为由尝试。
2. **禁止自查 UI**：不开模拟器 / 真机「看一眼」布局、配色、动画、滚动、IME 顶起；不做逐页走查与全量页面巡检（含「我挨个页面核对一遍」式的读码巡检——改为按用户报的现象定点读文件）。
3. **禁止代用户判定 UI**：不得用「代码看下来应该没问题」结案；UI 是否达标**只有用户能判**。
4. **禁止把 UI 验收塞进「一次到位」的自动化链条**（§8.2 第 3 步在 UI 域只到「编译 + 装机」，视觉/交互验收一律外挂给用户）。

### 9.2 UI 工作怎么交（标准动作）

- **我产出**：代码 + **验收清单**——① 去哪一页（入口路径）② 看哪几处（具体区域/状态）③ 期望看到什么 ④ 异常怎么描述回来（现象 / 截图 / 复现步骤）。清单写完**停手等**，不自行开 App 验证。
- **用户回报** → 我按现象**定点**定位与修改，改完再交下一版清单；不因一个 UI 问题去全量翻页。
- **装机照旧**：`adb install -r`（§5.2），装完即交清单，**不自行启动应用**。

### 9.3 允许的机器侧（不属于「动 UI」）

- 编译 `:app:compileDebugKotlin` / 单测 / `lineGate`；`@Preview` 注解**按要求写进代码**（编译期产物，不驱动运行）。
- `adb install -r` 装机、`adb logcat` / 崩溃栈 / `dumpsys package` 时间戳取证。
- 真机性能取证（内存 / 线程 / 帧）：**由用户操作、我只抓数据**，不代操作界面。

### 9.4 判据自检（动手前一句话）

这一步是不是在「开 App / 点东西 / 看界面」？是 ⇒ 立刻停手，写成验收清单交用户。
