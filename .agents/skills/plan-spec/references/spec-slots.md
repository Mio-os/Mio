# 阶段一架构契约 7 项必填槽位模板

每项须具体到类型、字段、路径与行为；确属不适用时写 `不适用——<一句话原因>`，禁止静默留空。各端具体静态红线直接引用 `.agents/rules/{rust-core,android-ui,android-testing,desktop-ui}.md`，此处不复述细节。

## 1. 唯一权威咽喉与强类型边界
- 指定全仓**唯一**负责该安全/业务不变量的函数或强类型（Make Illegal States Unrepresentable，能用新类型卡死的不用裸 `String`/`PathBuf`）；
- 对照 `plan-recon`《同类旁路清单》，确认所有入口全部强制经过该唯一咽喉，零侧门。

## 2. Rust 单源裁决与三端投影契约
- 后端权威字段、HTTP 状态码、错误语义与级联副作用广播范围；
- Desktop 与 Android 分别投影哪些字段、如何订阅热失效流（严禁客户端复制安全条件、吞错或脑补乐观成功态）；
- 需同步更新的 `docs/specs/` 机器契约文件（`contracts.json`、`provider_catalog.json`、`sqlite_columns_golden.json`）。

## 3. 并发、幂等、TOCTOU 与生命周期契约
- 原子写 / 单次读-验防 TOCTOU / 乐观锁 CAS / 资源锁 / 切换节点、工作区、会话时丢弃过期响应；
- 权限或偏好运行时热变更（授予、撤销、开关卸载）的即时生效与非破坏性回退；
- 异步卫生：明确哪些阻塞操作必须隔离至 `spawn_blocking` 或非主线程。

## 4. 敌对输入与跨平台差异矩阵（Fail-Closed）
列出本次涉及的敌对输入与预期拦截行为（表格呈现：输入场景 × 各端预期行为）：
- 权限/配置/越权边界、文件系统/软链/注入边界、损坏存档/脏键/越界值；
- Windows 开发机 vs Android/Linux 生产及测试环境差异（按涉及端对照 `rust-core.md` 与 `android-testing.md` 标明）。

## 5. 阶段一前置测试题单（交接 `code-tdd` 先红后绿）
每条写清 **编号 + 真实生产入口 + 输入条件 + 精确断言 + 变异杀死条件（删掉哪道防线必红）**：
- **正向核心题**：通过真实生产入口跑通主链路；
- **边界与跨平台题**：空值、竞态、热撤销、坏存档与跨平台边界；
- **敌对与越权负向题**：为每条关键防线至少配 1 道可杀变异负向用例（遵守 [writing-good-tests.md](../../code-tdd/references/writing-good-tests.md) 四大红旗）。

## 6. L0 门禁沉淀评估（可选）
评估本次反模式能否下沉为 L0 静态门禁或钩子（遵循 [write-hook-or-gate.md](../../skill-author/references/write-hook-or-gate.md) 5 项反绕过清单），适合则直接列入 `plan-tasks` 实施范围。

## 7. 终态封闭范围契约（DoD）、机械归零等式与历史边界（交接 `check-anti-faking` Step 1 逐条核销）
逐条编号（`D1` / `D2` ...）将本轮“什么才算真正做完”锁死为**有限封闭集合**，既防执行期缩水，也防跨会话审计无限扩界：
- **In Scope 机械归零等式**：每条必须绑定可脱离 `git diff` 独立复跑的源码扫描/门禁命令及硬阈值（如 `ratchet_debt == 0`、`--zero-debt` 退出码 `0`、只写不读 Token `== 0`、新入口分子 / 旧旁路分母达标率），禁止只用“彻底解耦/全部拆干净”等开放式形容词；
- **Out of Scope 书面封顶边界**：显式列出本轮**明确不做**的相邻维度、模块或阶段性 Ratchet 上限（长期跨会话边界须同步落盘对应 ADR 的《后果与非目标边界》）；凡已写入此处并获批的条目，后续独立审计只能记为“二期提案”，**严禁**判为本轮未兑现；凡**未**写入此处的范围，默认按 0 容忍全量兑现核销；
- **历史否决与实验适用边界**（涉及选型淘汰或 Spike 时必填）：记录被否决方案的版本/环境/重评前提（`REJECTED` 仅代表当前条件下未选用，不等同永久 `PROHIBITED`），实验须分开记录执行态（`PLANNED/RUNNING/COMPLETED/ABORTED`）与结论（`SUPPORTED/NOT_SUPPORTED/INCONCLUSIVE`）。
