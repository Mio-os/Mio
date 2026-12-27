---
name: check-anti-faking
description: 面向 Mio（Rust 核心、Desktop/Tauri、Android/Compose 与契约代码生成）的对抗式跨文件运行时真相、安全越权与测试真伪深度审计。在宣称多提交特性/安全/性能批次完成前、打包发版前，或被要求“深度评估 / 检查有没有掺假 / 查漏洞越权”时使用。
---

# Mio 对抗式深度安全与反掺假审计

**核心原则：测试全绿只能证明已有断言没挂，绝不能证明功能在真实运行时真的成立、没有越权漏洞、或测试没有掺假。**

本技能承担三阶段测试体系的**阶段三（测试真伪反查与对抗复检）**，通过跨文件动态链路推演、安全越权攻击面排查与无缓存实跑彻底揪出空操作代码、运行时幻觉与虚假弱测试。

## 一、四步对抗审计流程

### Step 1：完整定界与多轨独立只读并行审查
1. 解析完整提交区间（`git log --stat <base>..HEAD`）——特性跨越多个提交时，**严禁**只盯最后一个 commit 孤立审查；
2. 凡改动跨 >1 个平台或 >15 个文件，必须按轨道拆分派发独立只读 `research` 子代理（如 `core-rs` 安全/路径轨、`core-rs` 技能/配置/记忆轨、Android Kotlin/JNI 轨、Desktop & Android UI/跨端契约轨），要求每个审查者**通读全部改动文件及周边真实宿主调用链**，再由主控对全部 Critical 项亲自回到源码逐行复核。

### Step 2：跨文件运行时真相与安全越权对抗审计
绝不只看 diff 本身的几行代码，必须沿真实宿主环境把调用链追踪到底，完整对照 [references/security-and-runtime-checklist.md](references/security-and-runtime-checklist.md) 逐项攻防排查：
- **Rust 核心与安全边界**：唯一路径咽喉、软链跟随/不跟随、祖先根与 Android 挂载别名、OS `errno` 平台隔离、权限降级/热撤销、`config_patch` 重置自提权、两步绕过、零信任与防洗白、TOCTOU、Tokio 阻塞；
- **Desktop / WebView2 / Tauri**：`Z_CLASS` 叠层与遮挡、超时/失败假落盘、Vite/Vitest 配置对等、Sidecar 回收与并发临时文件、乐观状态脑补、保活页闭包；
- **Android / Compose / JNI**：默认主题与真实绘制通道、缓存键对齐、多进程/多重启生命周期、冷流退订丢 SSE、空白 `workspaceId` 静默、级联撤销同步、`RootCommandGuard`、退役 JVM 平行死代码排查。

### Step 3：逐文件测试真实性审计（四大红旗）
逐个检查本次新增或修改的所有测试文件，并对照 `plan-spec` 前置测试题单核销，严查四大掺假红旗：
1. **RF1 同义反复助手测试**：只测一行布尔表达式或常量字串，真实编排入口（`MainActivity`、Runner、真实 HTTP/Compose 宿主屏）零覆盖；
2. **RF2 绕过真实生产入口**：调内部 helper 或 mock 测 mock，绕开真实 SQLite、真实 `HttpServer`、真实 Coil `ImageLoader` 或真实 `SessionConfigScreen`；
3. **RF3 测试环境失明**：用 jsdom 证明 CSS 叠层，或在 Windows 主机上盲视 Unix `is_absolute("/")` / `errno 17` / `canExecute()` 差异，或在已有 Robolectric SDK 36 能力时仍用纯 JVM 假测；
4. **RF4 变异失明**：断言过弱（如只判非空、只测 `Strict` 漏 `Off`、只测相对路径漏绝对路径），即使把真实生产 Bug/安全洞放回去测试依然全绿。

### Step 4：交棒 `check-verify` 执行无缓存全量实跑
调用 **`check-verify`** 执行全部受影响端的无缓存验证（Android 必带 `--rerun`，绝不采信 Gradle `UP-TO-DATE`），记录精确退出码与通过/失败/跳过计数。

## 二、强制报告格式（写入会话 Artifact）

深度审计报告必须写入会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_audit.md`），清晰包含以下 4 个部分：
1. **真实工程 vs. 失效 / 幻觉 / 平行死代码**（开发侧与测试侧分开点明）
2. **按严重级别排列的问题清单**（Critical / Important / Minor，每项必带精确 `file:line`、源码级运行时推演证据与跨层复合链分析）
3. **逐文件测试质量矩阵**（每个测试文件真实证明了什么 vs 触发的红旗与漏掉的 Bug）
4. **无缓存实跑验证证据**（精确命令、退出码、套件与用例精确计数）
