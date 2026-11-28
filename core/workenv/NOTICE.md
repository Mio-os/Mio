# core:workenv — 外来源码与二进制溯源登记（NOTICE）

> 规矩住 `design/claude/ops.md` §1.5：原生可执行二进制只住 `src/main/jniLibs/<abi>/` 且强制 `lib*.so` 命名；
> 新增/替换任何二进制**同任务**登记本文件（来源 / 许可证 / sha256 / ABI / 验证记录）。
> 本文件是知情项 D14（GPL）与三级验证记录（方案 §3.9）的唯一落点。

## ① 静态二进制台账

| 文件 | 用途 | 来源 | 许可证 | sha256 | ABI | 验证 |
|---|---|---|---|---|---|---|
| `librg.so` | ripgrep：workenv_grep / workenv_glob 的 L1 引擎，同时经 `/opt/mcbin/rg` 暴露给容器 Shell | ripgrep 官方 GitHub Release **16.0.0** `ripgrep-16.0.0-aarch64-unknown-linux-musl.tar.gz`，musl 静态构建（+pcre2，NEON） | MIT / Unlicense 双许可 | arm64：`f2d163ba…77b8dc12`（全串见下方登记簿） | arm64-v8a | ✅ 官方 `.sha256` 校验通过 + ELF64 AArch64 核验 + RMX3823（Android 16）app-uid 探针实测 |

sha256 全串（落位时实算）：

```text
arm64-v8a/librg.so       f2d163ba909715818890c754b4faef6cff0d67025b503577a4700f8177b8dc12
```

**已移除随包件（2026-11-27 用户拍板）**：`libbusybox.so`（原 1.31.0 AArch32 静态件，Alpine 容器自带原生 64 位 busybox 且 32 位在新机存在兼容风险）与 `libjq.so`（原 jq-1.8.2 glibc 静态件，1.8MB 且 app-uid 裸 exec 必撞 seccomp，容器内可按需 `apk add jq`）已一并移出 APK 并清理对应探测/工具链逻辑；`LICENSES/GPL-2.0.txt` 仍因 `proot` 两件套（GPL-2.0-or-later）保留。

**ABI 收敛（2026-10-05 用户拍板）**：x86_64 在原生 Android 真机已绝迹（末代机型 2020 年前后；剩余理论形态仅 PC 模拟器/WSA，本项目测试策略全真机、x86_64 件从无任何真机验证）⇒ 随包二进制只留 arm64-v8a，`jniLibs/x86_64/` 已删除。x86_64 设备/模拟器降级安全性：`CapabilityProbe` 判缺 → 文件八件套自动回退 Kotlin 引擎、shell 回可读错误，**不崩溃**；rootfs 侧 `RootfsRegistry.specFor("x86_64")` = null（Doctor 判 Broken 可读原因）。

**缺席不阻塞**：`librg.so` 缺位/不可执行 → `CapabilityProbe` 判缺、`SearchEngines` 自动回落 Kotlin 引擎（功能完整只是慢）。

## ①b proot 两件套（M2 T13 落位，2026-10-04）

| 文件 | 用途 | 版本 | 来源 | 许可证 | ABI |
|---|---|---|---|---|---|
| `libproot_exec.so` | proot 主体（M2 L2 shell 面唯一执行通道，`workenv_shell` 消费；T15 执行链起接线） | 5.1.107.92（真机 `--version` 实测输出） | Termux 项目构建形态（**自包含**：依赖面仅系统库 libc/liblog，实测无第三方库依赖）；上游源码 = gitlab.com/proot/proot + github.com/termux/termux-packages 补丁集 | **GPL-2.0-or-later**（M2-D8 知情项：许可证全文已随包 `LICENSES/GPL-2.0.txt`；源码 offer = proot v5.1.107 tag + termux-packages `packages/proot`） | arm64-v8a |
| `libproot_loader.so` | proot 加载器（静态 ELF；exec 经 `PROOT_LOADER` 环境变量指其**绝对路径**定位） | 同批 | 同上 | 同上 | arm64-v8a |

sha256 全串（落位时 `Get-FileHash` 实算；x86_64 两件已随 2026-10-05 ABI 收敛删除——原登记 exec `29ad3f63…5a02` / loader `914564ea…99b3`，见 §① 收敛注记）：

```text
arm64-v8a/libproot_exec.so    06c4b8d620c960e2ae873786e81dc04d797b5af47967819b5ec4cbb7635590c9
arm64-v8a/libproot_loader.so  44ef39c1e1a18c09f6e4c4b5d6f8bba82d30596598bd155ec162d05c5122ff04
```

**渠道漂移知情项（M2方案 §3.9 首选与兜底双双不可达，2026-10-04 全网实探）**：
① 官方静态通道仅存 x86_64 件——`proot.gitlab.io/proot/bin/proot` = v5.3.1 但 ELF machine=0x3E（x86_64），无 aarch64；`proot-me/proot-static-build` GitHub release 仅 v5.1.1 x86_64 资产。
② Termux 官方仓库现版 `proot_5.1.107.96` 已改为**非自包含**（依赖 `libtalloc.so.2` + `libandroid-shmem.so`；真机裸跑实测 `CANNOT LINK EXECUTABLE … libtalloc.so.2 not found`），且 `.so.2` 版本后缀违反 `lib*.so` 打包规约（ops.md §1.5），补齐需再随包两库 + 运行期符号链接农场 + LD_LIBRARY_PATH 操纵，复杂度失控弃用。
③ 方案兜底「自编 musl 静态」本机不可达（无 WSL / 无 docker，Windows 无 musl 交叉链）。
⇒ 采 Termux **自包含 .92 形态**。exec 为 Android linker64 动态自包含（仅 libc/liblog 系统库，任意 exec 上下文可跑），loader 为纯静态。

**验证记录（方案 §3.9 三级）**：一级（adb push `/data/local/tmp` exec，PEFM00 2026-10-04）四项全绿——`--version` = 5.1.107.92 exit 0；裸 ptrace `/system/bin/true` exit 0（**ptrace 硬门过**：ColorOS · Android 10 · yama/SELinux 无拦截）；bind 挂载 `-b /system/bin:/bin /bin/id` exit 0（guest 进程执行链全通）；`PROOT_TMP_DIR` 指自定义目录后 Termux 内置路径告警清零（env 三件设计实证）。二级（release 装包后 nativeLibraryDir exec）✅ **2026-10-05 RMX1971 · Android 11**（release 包 `minechat-release-20261005-02-11.apk` 装后 nativeLibraryDir/arm64：proot `--version`=5.1.107.92 / rg 15.2.0 / jq 1.8.2 三件 exec 绿 + 裸 ptrace `/system/bin/true` exit 0 = **Android 11 ptrace 硬门过** + bind `-b /system/bin:/bin /bin/id` exit 0 + busybox 符号链接农场横幅 exit 0）；三级（`workenv_shell` 端到端）归用户流程 AI 会话（2026-10-05 企业规定 UI/会话类验收归用户自测）。**app-uid 层（2026-10-05 新增，CapabilityProbeSmokeTest 插桩进程 = 真 app 同语境：untrusted_app 域 + zygote seccomp）**：proot `--version` exit 0 + **裸 ptrace `/system/bin/true` exit 0 = ptrace 硬门应用内实证**（此前一级/二级全在 adb shell 域——shell 无 zygote seccomp，「adb 绿 ≠ 应用内绿」语境盲区自此层补齐；M2 shell 物理前提自此有真 app 语境实锤）；jq 于 proot 追踪下 `--version` = jq-1.8.2 exit 0（proot 拦截 seccomp SIGSYS 仿真 -ENOSYS 实录：`set_robust_list`/`rseq` 两腿均转，farm jq 容器内消费实证成立；jq 裸 exec 例外详录 §①）。原「x86_64 两件无真机」知情项随 ABI 收敛**作废**（件已删除）。
**注**：构建内嵌 Termux 前缀临时目录缺省（告警 `can't canonicalize /data/data/com.termux/files/usr/tmp/`）⇒ 运行时**必须**设 `PROOT_TMP_DIR`（T15 ProotCommand env 三件已列，M2方案 §3.4）。

**缺席不阻塞**：proot 缺位/不可执行 → `CapabilityProbe.proot=false`，`workenv_shell` 回「❌ proot 不可用（本机限制）」可读文本，**L0/L1 文件八件套照常**（分层降级成立，M2方案 §5）。

## ①c rootfs 镜像（不随包 = 非分发物，2026-10-05 M2 T14；M3 多容器增补见节末）

**Alpine Linux rootfs 不打包进 APK**——运行时按需从官方源下载，故本模块不「分发」Alpine，无随包许可证义务；此节只登记来源与校验口径供溯源。

- **内置镜像源表代码写死**（`linuxenv/RootfsRegistry.kt`）：Alpine **3.24.4**（v3.24 latest-stable 点版本），单 ABI **aarch64**（x86_64 镜像 spec 已注销，`specFor("x86_64")` = null）。
- **sha256 全串硬编码**（抄官方 `.sha256` 与 `latest-releases.yaml` 双校验件）：
```
aarch64  alpine-minirootfs-3.24.4-aarch64.tar.gz  4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de  (4029843 B)
```
（原 x86_64 行 `c5ca053c…388677` (3701382 B) 随 ABI 收敛注销，见 §① 收敛注记。）
- **failover 源序**（`RootfsImageSpec.urls`，主源在前）：dl-cdn.alpinelinux.org → 阿里云镜像 → 中科大镜像 → tuna（末位兜底；tuna 当前网络 403，带 UA range-GET 亦拒，故列末位）。
- **许可证**：Alpine rootfs = 各上游包各自许可证的聚合（Alpine 官方发行），我方**不再分发**（运行时下载），仅在设备本地 `rootfs/` 目录缓存；升级 = 改常量出新 imageId，旧树并存至新装成功后由 uninstall 全清。
- **知情项**：下载链的 sha256 硬验是唯一完整性保证，源被投毒则校验不符自动换源，不换校验值。（原「x86_64 件无真机实测」知情项随 ABI 收敛作废。）

**M3 多容器增补（2026-10-21，M3方案 M3-D1/D5/D7；用户明令修订口径）**：
- **自定义容器 = 用户输入 URL**（`workenv/containers.json` 登记表持久）：sha256 输入位**可选**——填了 = 全串硬验（不符拒装）；**不填 = 跳验装「未校验」容器**（`RootfsMeta.verified=false`，容器列表页标红警示）。原「用户永不输入 URL」口径**作废**；内置官方条目（Alpine）硬验口径不动。
- **责任口径**：自定义容器非我方分发物、亦非我方核验物——**rootfs 内容安全与 ABI 正确性由用户自负**（AI 在未校验容器内跑命令 = 第三方内容以 app uid 执行，标红 + 添加弹窗警示为知情项，不拦执行；审批闸门照常兜底）。无 failover（单源直链）、无总量字节数（下载进度不定量）。
- 卸载 = 按镜像目录删（多容器并存互不影响）；**删除登记对齐条目与自定义条目同权**（删树 + 删登记一步走；默认绑定由官方常量合成不受登记增删影响——2026-10-21 用户修正批修订，原「对齐条目不可删登记」作废）。

## ② 外来源码

本模块 Kotlin 源码全部自研（无 vendored 树）。算法语义参照 ripgrep 官方 CLI 契约（--hidden/--no-ignore/-e/-g、exit 0/1/≥2），参照的是**公开文档语义**而非源码移植，无许可证义务。
