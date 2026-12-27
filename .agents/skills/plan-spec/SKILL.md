---
name: plan-spec
description: 在 Mio 方案方向确定、完成代码侦察后，于拆解任务和编写代码之前锁定架构契约、安全边界、跨端协议与前置测试题时使用。
---

# Mio 架构契约、安全边界与前置测试题

**核心原则：按 Boehm 1-10-100 缺陷成本规律，在成本为 1 的编码前阶段，用强类型契约和前置负向测试题把越权、旁路、三端漂移和假测试彻底锁死。**

本技能同时承担三阶段测试体系的**阶段一（前置测试题设计）**——产出的测试题单直接交接给编码期 `code-tdd` 先红后绿落地，并在编码后由 `check-anti-faking` 逐项核验。

## 保存位置

写入会话 Artifact（`<appDataDir>\brain\<conversation-id>\<topic>_spec.md`），**严禁**创建 `docs/superpowers/`；涉及长期架构演进决策时另行沉淀进 `docs/adr/`。

## 必须填满的 6 项硬契约槽位

每项均须具体到类型、字段、路径与行为；确属不适用时必须写明 `不适用——<一句话原因>`，禁止静默留空：

### 1. 唯一权威咽喉与强类型边界
- 指定全仓**唯一**负责该安全/业务不变量的函数或强类型（Make Illegal States Unrepresentable）：
  - 能用新类型卡死的不用裸 `String` / `PathBuf`（例如非空 64 位 `BundleSha256`、`ValidatedPath(Follow | NoFollowLeaf)`、唯一内置 `RootCommandGuard` 的特权执行器）；
- 对照 `plan-recon` 的《全仓旁路清单》，逐条确认所有入口（主 Runner、`code_exec`、插件桥、HTTP、JNI、同类工具）全部强制经过该唯一咽喉，零侧门。

### 2. Rust 单源裁决与三端投影契约
- 明确后端权威字段、HTTP 状态码、错误语义与级联副作用（如撤销 A 同时撤销 B 时的权威广播范围）；
- 明确 Desktop 与 Android **分别只投影哪些字段、如何订阅热失效流**，明确禁止客户端复制安全判断、吞错或脑补乐观成功态；
- 列出需要同步更新的机器契约文件：`docs/specs/contracts.json`、`docs/specs/provider_catalog.json`、`docs/specs/sqlite_columns_golden.json`。

### 3. 并发、幂等、TOCTOU 与生命周期契约
- 并发与 TOCTOU：声明原子写/读-验单次化、乐观锁（CAS）、资源锁（含 `code_exec` 并发调用）、以及切换节点/工作区/会话时丢弃过期异步响应的策略；
- 运行时热变更：权限动态授予/撤销（`MANAGE_EXTERNAL_STORAGE`、ADB/Root 档位）后的实时生效与回退行为；
- 异步卫生：明确哪些阻塞操作（JNI `call_bridge_sync`、目录遍历/哈希、子进程）必须隔离到 `spawn_blocking`，不阻塞 Tokio 工作线程。

### 4. 敌对输入与跨平台差异矩阵
针对本次改动，逐项明确预期拦截行为（Fail-Closed）：
- **权限与配置边界**：未绑定会话、两步组合绕过/洗白、跨工作区/跨会话越权、`workspaceId != workspaceCwd`、配置重置保留安全受限键、会话 `localTools` 隔离；
- **文件系统与注入边界**：软链与悬空软链（含根目录本身）、祖先目录删移保护、dotfile 与内部 `.tmp` 子目录、Windows 尾随 `.`/空格与大小写、XML/提示词边界逃逸、总字节上限防 DoS；
- **Windows 开发机 vs Android/Linux 生产差异**：Unix `Path::is_absolute("/")`、OS `errno` 必须 `#[cfg(unix)]`/`#[cfg(windows)]`、Android 挂载别名（`/storage/emulated/0`、`/sdcard`、`/mnt/user/0/primary`、`/data/media/0`）。

### 5. 阶段一前置测试题单（必须交接给 `code-tdd`）
提前列出三类**可杀变异的真入口测试题**，每条写清 **真实测试入口 + 输入条件 + 精确预期断言**：
- **正向核心题**：验证主功能通过真实生产入口跑通；
- **边界与跨平台题**：覆盖空值、切换竞态、热撤销、Windows/Unix 路径与错误码边界；
- **敌对与越权负向题**：为上述每一条关键防线至少配 1 道“**如果把这条防线删掉，该测试必须立刻变红**”的负向用例（明确禁止 mock 测 mock、禁止只测 1 行 helper、禁止只测 `Strict` 漏测 `Off`、禁止 Android 编排测试不渲染真实宿主 Screen）。

### 6. 门禁沉淀评估（可选）
评估本次发现的反模式能否机械化拦截（如 `hygieneGate`、`contractGate`、Gradle 门禁），若适合则直接列入实施范围，从根源杜绝同类复发。

<HARD-GATE>
凡涉及跨端、权限/安全、存储、配置、技能或协议变更，上述契约与前置测试题单**未经用户确认**，严禁进入 `plan-tasks` 拆解与编码。
</HARD-GATE>

## 红旗警报

| 借口念头 | 真实情况 |
|---|---|
| “安全校验顺手在前端和后端各写一句就行了” | 三端各写一遍必然有一端写岔，裁决权必须 100% 锁死在 Rust 契约里。 |
| “测试题等写完代码再补吧” | 写完代码再补测试只会顺着已有实现写正向用例，漏掉全部越权与变异盲区。 |
| “`Option<String>` 传 `sha256` 方便兼容旧调用” | 可选空串就是静默跳过指纹校验的后门，必须用非空强类型或明确报错收口。 |
| “我本机是 Windows，Unix 差异应该不会出事” | `errno 17`（`EEXIST` vs `EXDEV`）和 `Path::new("/").is_absolute()` 已多次在 Windows 绿灯下埋雷，必须在契约期显式标明。 |
| “这条边界太偏了，先写个 TODO 以后处理” | 契约里留 TODO 等于给编码期开旁路绿灯，要么现在封死，要么显式列入非目标请用户确认。 |
