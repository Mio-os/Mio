# Flaky 偶发测试复现、CI 日志深读与本地对齐排障手册

> 来源融合：Next.js `flaky-tests.md`、`ci-reading.md` 与 `local-repro.md` 全量实战细则，已平滑适配 Mio 三端与 Windows PowerShell 5.1 环境。

## 目录

- [一、Flaky 偶发测试复现与定位](#一flaky-偶发测试复现与定位)
  - [1.1 复现优先（改代码前必做）](#11-复现优先改代码前必做)
  - [1.2 编写防抖动测试（Flake-Safe Tests）](#12-编写防抖动测试flake-safe-tests)
  - [1.3 诚实汇报与 Fail-Closed 二分定位（Report & Bisect）](#13-诚实汇报与-fail-closed-二分定位report--bisect)
- [二、CI 日志直读与分诊铁律](#二ci-日志直读与分诊铁律)
  - [2.1 分诊优先级与失败精准归类](#21-分诊优先级与失败精准归类)
  - [2.2 核查基线与外部基础设施故障](#22-核查基线与外部基础设施故障)
  - [2.3 安全重跑策略](#23-安全重跑策略)
  - [2.4 多轮重试与 Canary Attempts 深挖](#24-多轮重试与-canary-attempts-深挖)
  - [2.5 仅文档变更运行（Docs-Only Runs）陷阱](#25-仅文档变更运行docs-only-runs陷阱)
  - [2.6 完整枚举 Jobs 与 Checks（防分页截断）](#26-完整枚举-jobs-与-checks防分页截断)
  - [2.7 直接拉取与检索 Job 日志](#27-直接拉取与检索-job-日志)
  - [2.8 新增/变更测试的并发抖动检测（Flake Detection）](#28-新增变更测试的并发抖动检测flake-detection)
  - [2.9 CI 排障汇报规范与状态工具卫生](#29-ci-排障汇报规范与状态工具卫生)
- [三、本地与 CI 对齐复现指南](#三本地与-ci-对齐复现指南)
  - [3.1 对齐 CI 任务模式](#31-对齐-ci-任务模式)
  - [3.2 对齐 CI 环境变量与特性开关](#32-对齐-ci-环境变量与特性开关)
  - [3.3 隔离性验证铁律](#33-隔离性验证铁律)
  - [3.4 单次落盘、反复检索日志分析法](#34-单次落盘反复检索日志分析法)

---

## 一、Flaky 偶发测试复现与定位

### 1.1 复现优先（改代码前必做）

1. **先完整记录 CI 失败指纹，再动任何代码**：记录测试文件路径、具体用例名、断言内容、运行模式（dev / release / start）、构建器或目标平台、环境变量开关、Workflow Run ID、Attempt 编号以及精确的 Commit SHA。
2. **在完全一致的模式与构建器下复现**：尝试任何修复之前，先在未修改代码上采一次基线失败计数，确认能复现同一签名。
3. **多数偶发竞态需要 CPU 饥饿压力才能稳定触发**，务必同时尝试两种压测手法：
   - **单核/双核绑核挤占**：把测试进程与若干空转忙循环（busy loop）绑定到同一颗 CPU 上（Linux 使用 `taskset -c 0`；Windows PowerShell 5.1 使用进程亲和性掩码）：
     ```powershell
     # 将当前测试会话进程绑定到 CPU 0–1（掩码 3 = 0b11），再启动目标测试
     (Get-Process -Id $PID).ProcessorAffinity = 3
     ```
   - **全核饱和 + 提高并发度**：在全部 CPU 核心上启动背景忙循环，同时提高测试 runner 的并发度，放大调度抖动与锁争用。
4. **仅在完全相同条件下做前后对比**：只比较同一 Commit、同一命令、同一系统负载和同一台机器上的计数结果。
5. **无重试循环连跑**：
   - 整文件连跑采用“零重试 + 显式轮次 + 单并发”策略（例如 `--retries 0 --runs <n> --concurrency 1 <file>`；在 Rust 中用循环跑 `cargo test -p <crate> <test> -- --nocapture`；在 Desktop Vitest 中循环跑单文件并禁用重试；在 Android Gradle 中单用例配合 `--rerun`）；
   - 单用例聚焦时使用测试框架的精确过滤参数（如 `-t` / `--tests` / exact test name），避免无关用例稀释采样。
6. **人工注入延迟（`sleep`）仅用于验证竞态机理假设**：人工延迟可以帮助解释为什么发生竞态，但**绝不能替代与 CI 等价的真实失败复现**。
7. **排查时序竞态必须写入独立时间戳日志**：为每次运行把带时间戳的请求或事件日志写入各自独立的日志文件；**严禁把缓冲后的标准输出（stdout）时间戳当作真实时序证据**（行缓冲/块缓冲会彻底扭曲事件发生顺序）。

### 1.2 编写防抖动测试（Flake-Safe Tests）

1. **只用条件重试或事件驱动等待，严禁固定 `sleep`**：始终使用轮询重试 helper（如 `retry()` / `waitFor` / `waitUntil`）或显式状态/事件回调等待，绝不写固定毫秒睡眠。
2. **开发模式下按需编译/挂载需等待稳定锚点**：在 dev 模式（如前端热重载、路由首次访问、按需编译或动态加载页）中，新访问的路由/页面可能会按需触发编译或异步水合；务必为目标页提供稳定的 DOM/语义选择器，先等该选择器就绪，再断言页面正文内容。
3. **显式控制客户端路由请求，勿盲信 Network Idle**：在前端/E2E 测试中，等待“网络空闲（network idle）”往往会混入无关的预取（prefetch）、心跳或后台轮询请求；应使用确定性的路由拦截/编排原语（如显式请求门闸、受控导航触发器）精确控制待测请求何时放行。
4. **区分浏览器合成点击与 DOM 原生点击对空闲回调的影响**：在 Playwright 等端到端自动化中，对可交互元素执行 `page.click()` 在静态页面上可能把后续 `requestIdleCallback` 推迟到下一次渲染才触发；如果测试逻辑依赖空闲回调时机，需核实是否应改用 DOM 级 `element.click()` 作为触发方式。
5. **通过“零重试并发连跑”抖动检测试金石**：CI 的抖动门禁通常会对新增或改动过的测试文件以 `--retries 0` 并发执行 3 次；任何修复在提交前至少应通过本地连续 `>= 3` 轮无重试复跑（高风险竞态建议 `20–30` 轮）。
6. **严禁把快照断言包裹在重试循环里**：不要在 `retry()` 内部直接调用 Snapshot 匹配器（如 Jest/Vitest snapshot）；应当先轮询等到目标纯值（plain value）稳定，退出重试后再执行一次快照断言。
7. **保持并发测试彼此完全隔离**：每个并发测试必须使用唯一的可变临时文件/目录与动态端口（如 `listen(0)` 或动态空闲端口分配器），禁止共享固定端口号、固定临时路径或全局单例状态。
8. **避免把无关新用例塞进已有并发隐患的旧测试文件**：修改既有测试文件会导致抖动检测对该文件内的全部用例并发重跑；若旧文件本身存在无关的并发竞争隐患，应将新用例放入独立的测试套件文件中。
9. **在 Teardown 阶段彻底关闭服务器、连接与后台任务**：即便所有业务断言均已通过，若 `afterAll` / `Drop` / 清理钩子因句柄泄漏、长连接未关闭或子进程未回收而超时，整套测试依然会被判失败。

### 1.3 诚实汇报与 Fail-Closed 二分定位（Report & Bisect）

1. **按“用例 + 负载条件”汇报原始次数分母**：一律写具体原始计数（例如“单核压载下 17 次运行失败 7 次：`7 of 17 runs`”）；**严禁根据小样本编造失败率百分比，或使用“从不（never）”“总是（always）”等绝对措辞**。
2. **明确标注“观测事实”与“推断假设”**：将推测的故障机理明确标为假设（hypothesis），直到收集到能把该机理与其他备选解释区分开的决定性证据。
3. **同一 Commit SHA 上重跑转绿不等于“与本 PR 无关”**：同 SHA 一次红、一次绿只证明故障具有间歇性（intermittency），绝不证明当前变更未引入该竞态。
4. **`git bisect` 自动化脚本必须 Fail-Closed（失效闭锁）**：
   - 仅当目标测试**确实执行并明确通过**时才返回 `0`（标记 `good`）；
   - 遇到编译失败、依赖安装异常、环境抖动等任何无关失败时，必须返回退出码 **`125`**（通知 `git bisect` 跳过该提交），严禁误标为 `good` 或 `bad` 污染二分结果。
5. **用跨历史稳定的判定条件识别缺陷并隔离产物目录**：当跨数百个提交做二分时，报错文案可能随历史演进变化，应使用稳定的结构化判据（退出码、核心断言模式或行为结果）检测缺陷；为每次运行分配独立的日志目录，并为并行执行的测试二进制分配独立的缓存目录。

---

## 二、CI 日志直读与分诊铁律

当快捷状态脚本无法回答问题——例如排查更早的重试轮次（earlier attempts）、根因不明的红灯 Job，或表面转绿但暗藏抖动重试的运行记录——直接调用 GitHub API 与日志流查证。

### 2.1 分诊优先级与失败精准归类

遇到同一批次多个 CI 红灯时，严格按 **`Build > Lint > Types > Tests`** 自顶向下清障：先修构建、代码生成、静态门禁与类型检查等上游级联错误，避免把时间耗费在由编译/契约失步引发的假测试报错上。

对单个失败 Job 归类时，严格遵守以下 5 条防误判原则：

1. **穿透聚合汇总 Job**：类似汇总门禁 Job（通过 `needs:` 聚合多个上游任务）变红时，它本身通常没有业务报错；必须向下钻取其依赖链中真正 `failure` 或 `cancelled` 的子 Job。
2. **严禁仅凭 Job 名称后缀判断失败阶段**：矩阵任务调用可复用工作流（reusable workflow）时，Job 名称末尾常带有统一后缀（如 `... / build`），即便真正挂掉的是里面的测试步骤，名字看起来仍像构建失败。必须直接查询该 Job 的失败步骤列表：
   ```powershell
   gh api "repos/<owner>/<repo>/actions/jobs/<job-id>" `
     --jq '.steps[] | select(.conclusion=="failure") | "\(.number) \(.name)"'
   ```
3. **遇到被取消（`cancelled`）的分片，重跑前必先读日志**：分片被取消既可能是某个用例卡死触发 Job 超时，也可能是日志里早就出现了真实断言失败。比对日志中的启动标记与完成标记（例如 `Starting <file> retry N/2` 与 `<file> finished on retry N/2`），找出取消瞬间仍在运行的挂起用例；同时查询 Check-Run 注解确认是否发生超时：
   ```powershell
   gh api "repos/<owner>/<repo>/check-runs/<check-run-id>/annotations"
   ```
4. **把 `skipped` 当作条件分支结果，而非故障或通过**：下结论前先阅读工作流 YAML 中对应 Job 的 `if:` 与 `needs:` 条件（例如某些自动重试工作流在未达到第 3 次尝试前会刻意跳过汇总报告 Job）。
5. **按测试文件名归并失败，不要按分片编号归并**：CI 分片（shard）会按历史耗时动态重平衡，同一测试文件在两次运行中可能落在不同分片编号下。

### 2.2 核查基线与外部基础设施故障

1. **与精确 Base SHA 对照**：PR 的 CI 运行在合并预览引用 `refs/pull/<N>/merge` 上，因此主干的新提交可能影响 PR 检查结果。务必核对精确 Base SHA 对应的 Check Runs 与日志：
   - 注意：即便报错文件不在当前 PR 的修改清单内，仍可能由本 PR 修改的调用方、依赖项、配置或测试间接引起；因此必须比对失败指纹，必要时在 Base SHA 本地复现；
   - 仅在确认主干基线已修复后才执行 Rebase，避免盲目变基掩盖问题。
2. **识别常见外部/基础设施故障（但仍须通读日志确认，不可凭标题臆断）**：
   - 包管理器策略拦截（如 `ERR_PNPM_NO_MATURE_MATCHING_VERSION ... minimumReleaseAge`，即选中了比最小发布冷静期更新的包版本）；
   - 大量彼此无关的 Job 在工具下载阶段快速报错 `curl: (22) ... 504` 等上游网关超时；
   - 没有任何子 Job 生成的 `startup_failure`（通常为工作流语法、权限或 Runner 调度异常）；
   - 上游构建产物/预览包等待步骤（如等待 Artifact / Tarball）超时，阻断下游测试矩阵。
3. **堆叠 PR 门禁（Stack CI Gate）跳过不等于通过**：若前置 PR 变红导致堆叠门禁跳过了当前 PR 的测试矩阵，这些被跳过的 Job **不能**当作通过证据；未经负责人明确批准，绝不私自贴绕过（bypass）标签。
4. **独立归类 Teardown 失败**：如果日志显示所有业务断言全部通过，仅在 `afterAll` / 资源清理阶段超时，应明确汇报为 **Teardown 失败**，不要与业务逻辑断言失败混为一谈。

### 2.3 安全重跑策略

1. **等整次 Workflow Run 结束后再重跑**：Run 仍处于 `in_progress` 状态时，GitHub API 会拒绝部分重跑请求。
2. **只重跑失败的 Job，不整单浪费算力**：
   ```powershell
   gh run rerun <run-id> --failed
   ```
3. **严守无关失败的重跑次数上限**：对疑似外部偶发导致的失败设置严格的重跑上限，不得无限重跑刷绿。
4. **正确解读重跑结果**：
   - 同 SHA 重跑转绿 → 仅说明是间歇性故障（flaky），**不能**证明与当前代码无关；
   - 同 SHA 连续复现完全相同的失败签名 → 属于稳定/持续性故障的强证据，必须立刻转入调查，禁止继续重跑。

### 2.4 多轮重试与 Canary Attempts 深挖

当仓库配置了主干自动重试工作流（如监听主干完成的 `build-and-test` / `build-and-deploy`，在必选 Job 失败且 `run_attempt < 3` 时于同一 Run 内自动重跑失败 Job 并递增 `run_attempt`）时，须警惕以下 6 个统计与取证陷阱：

1. **最终绿灯且 `run_attempt >= 2` 必然隐藏了至少一次早期红灯**：默认的 `/jobs` 接口与普通状态工具只返回**最新一次 attempt**。要查清早期失败，必须逐轮拉取每个 attempt：
   ```powershell
   gh api "repos/<owner>/<repo>/actions/runs/<run-id>/attempts/<n>/jobs?per_page=30" --paginate
   ```
2. **`/attempts/<n>/jobs` 返回 404 表示该轮次不存在**：可据此确定最大有效 attempt 序号。
3. **统计首次执行通过率时必须过滤 `run_attempt == 1`**：重跑会为失败项生成新的 Job ID，而前一轮已通过的 Job 会被直接复制到下一轮 attempt 中；若不筛选 `run_attempt == 1`，会严重重复计数。
4. **`workflow_run` 触发的重试工作流其 `head_sha` 可能与被重试目标不一致**：切勿直接拿重试工作流本身的 `head_sha` 当成目标提交，必须从重试工作流日志中提取其明确指向的目标运行与 Job（例如 `Using conclusion 'failure' from .../runs/<run-id>/job/<job-id>`）。
5. **同一 Commit 可能挂有多个 Workflow Run 与 Check Suite**：汇报结论时必须明确写出工作流名称（如 `build-and-test`），避免张冠李戴。
6. **汇报前重新读取 `run_attempt`**：在自动重试进行期间，`run_attempt` 数值会动态递增，汇报前必须刷新一次最新状态。

### 2.5 仅文档变更运行（Docs-Only Runs）陷阱

部分工作流会在前置变更检测步骤中判定 `docs-only = true`，从而跳过所有重量级测试 Job 但仍让整条工作流显示绿色成功：

- **通过名称展开形态识别是否真跑过**：未展开的抽象 Job 名称（如 `test dev`）通常意味着矩阵任务被整体跳过；展开后的分片名称（如 `test prod (9/10, ...)`）才表示实际执行过。
- **纯 Markdown 改动未必自动进入 `docs-only`**：必须核对具体变更门禁条件（例如修改根目录规则或契约相关文档可能触发全量检查）。
- **铁律：`docs-only` 绿灯绝不能作为“某个 Flaky 测试已通过”的证据**。

### 2.6 完整枚举 Jobs 与 Checks（防分页截断）

大型 Workflow Run 往往包含超过 100 个 Job，单页响应极易造成“看起来已经列全”的假象：

```powershell
# 分页枚举所有失败/超时/取消的 Job
gh api "repos/<owner>/<repo>/actions/runs/<run-id>/attempts/<n>/jobs?per_page=30" --paginate `
  --jq '.jobs[] | select((.conclusion // "running") | test("failure|timed_out|cancelled")) | {name, id, conclusion}'

# 单独读取权威总数 total_count 做分母校验
gh api "repos/<owner>/<repo>/actions/runs/<run-id>/attempts/<n>/jobs?per_page=1" --jq '.total_count'
```

分页核销 3 条纪律：
1. **只有当去重后的已列举 Job 数量严格等于 `total_count` 时，才可信任统计计数**。
2. **对 5xx 响应做重试，绝不把错误响应体计入 Job 数据**：单页数据过大容易触发 API 5xx，此时应主动缩小 `per_page`（如 `30`）分页拉取。
3. **追踪单个 Check 在某 Commit 下的全部历史尝试**：
   ```powershell
   gh api -X GET "repos/<owner>/<repo>/commits/<sha>/check-runs" `
     -f check_name="<exact job name>" -f filter=all -f per_page=100 --paginate
   ```

### 2.7 直接拉取与检索 Job 日志

在 PowerShell 5.1 中将单个 Job 日志拉取并剥离 ANSI 转义序列落盘分析：

```powershell
# gh >= 2.97 必须传 --allow-escape-sequences 才会输出含 ANSI 转义符的日志；旧版 gh 若报未知参数则省略该标志
$rawLog = gh api --allow-escape-sequences "repos/<owner>/<repo>/actions/jobs/<job-id>/logs"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
($rawLog -replace '\x1b\[[0-9;]*m', '') | Set-Content -Encoding UTF8 "$env:TEMP\job-<job-id>.log"
```

读日志 6 大要点：
1. **核查 `gh` 版本与落盘内容后再采信“未搜到”**：`gh` 2.97+ 默认拒绝输出含 ANSI 转义序列的 Job 日志，除非传入 `--allow-escape-sequences`；更旧版本则不支持该选项。先检查落盘文件是否非空且内容完整，严禁把空文件或报错输出上的搜索未命中当作“无错误证据”。
2. **同一 Run 中其他 Job 仍在运行时，已完成的 Job 已可直接拉取日志**：无需苦等整条 Run 跑完即可先行取证。
3. **重点检索标记**：
   - `Starting <file> retry N/2`（进入重试）
   - `finished on retry N/2`（重试后通过——隐藏 Flake 信号！）
   - `failed to pass within 2 retries`（耗尽重试彻底失败）
   - ` ●`（测试框架失败用例头）
   - `FAIL `（失败套件汇总行）
4. **过滤超长单行转储块**：部分测试框架会把失败文件的完整输出拼成一整条极长的 `--test output start-- ... --test output end--` 单行，检索摘要时先将其剔除，防止刷屏淹没关键行：
   ```powershell
   Select-String -Path "$env:TEMP\job-<job-id>.log" -Pattern 'FAIL | ●|finished on retry|failed to pass within' |
     Where-Object { $_.Line -notmatch '--test output start--' }
   ```
5. **排查隐藏抖动要主动搜索绿灯日志**：当测试 runner 在单次 Job 内部默认重试每个文件 2 次时，整次 Job 可能是绿的；主动在绿灯日志里检索 `finished on retry` 和 `failed to pass within` 才能挖出潜在 Flake。
6. **识别进程崩溃信号**：日志中若出现开发服务器/运行时以 **`signal 139`（SIGSEGV）** 或同类原生段错误异常退出，即便后续重试侥幸通过，也属于真实的运行时严重缺陷，严禁当作无害抖动忽略。

### 2.8 新增/变更测试的并发抖动检测（Flake Detection）

CI 的抖动检测任务通常会对本 PR 新增或修改的测试文件执行“并发 3 次 + `--retries 0`”压测：
- 该机制不仅运行你新加的用例，还会同时并发运行**同一文件内所有既有用例**；
- 本地复现时，先确认对应端的无重试连跑命令能够稳定通过，再提交验证。

### 2.9 CI 排障汇报规范与状态工具卫生

1. **汇报必含 7 要素**：Workflow Run ID、Attempt 编号、Commit SHA、Workflow 名称、Job 名称、失败 Step 编号与名称、以及具体测试文件路径。
2. **严格区分事实与推论**：观测到的原始日志/状态与分析推断必须分栏或显式标注。
3. **汇报原始计数与扫描窗口**：写明“在最近 14 天 / 20 次运行中观察到 3 次”，禁止拿小样本外推百分比或“从不发生”。
4. **状态辅助脚本产物卫生**：自动化抓取/汇总脚本生成的 `results/` 与 `intermediate/` 等中间目录必须处于 `.gitignore` 覆盖下，严禁污染工作树；若脚本没有 `--help` 模式，调用前先阅读源码参数解析逻辑，勿盲传未定义选项。

---

## 三、本地与 CI 对齐复现指南

### 3.1 对齐 CI 任务模式

- 若存在与 CI 同构的 Linux 远程/容器复现环境，优先在未提交变更上直接运行同构复现，避免本地全量重编差异；
- 若仅在本地复现，务必严格匹配 CI 失败 Job 对应的构建模式与目标配置：
  - **Rust 核心**：区分 debug 与 `--release`、feature flags 及单测/集成测目标；
  - **Desktop / Web**：区分 dev 模式与生产构建模式（`pnpm.cmd test` / `pnpm.cmd build`）、打包器配置；
  - **Android**：区分 `:app:compileDebugKotlin` / Robolectric 单元测 / 仪器化测试及 `--rerun` 无缓存标志。

### 3.2 对齐 CI 环境变量与特性开关

先阅读对应 CI 工作流 YAML 中该 Job 注入的全部环境变量，并在本地精确镜像：
- 核对所有影响编译期替换、行为特性门控或运行模式的开关变量（例如打包器选择变量、特性开关变量、测试模式变量、`CI=true`、`HEADLESS=true`、`RUST_BACKTRACE=1` 等）；
- 在 Windows PowerShell 5.1 中使用临时会话环境变量注入并在单命令内执行：
  ```powershell
  $env:CI = 'true'; $env:RUST_BACKTRACE = '1'
  # 运行对齐 CI 的目标测试命令
  ```
- **严禁开启跳过隔离的快捷开关（如跳过包隔离/跳过契约校验/跳过干净环境准备）去验证模块解析、入口导出或编译期路径修复**。

### 3.3 隔离性验证铁律

凡验证以下三类修复，必须在**完整隔离模式**（不跳过依赖隔离、不复用陈旧编译缓存、不走开发期捷径）下完整重跑确认：
1. 模块解析（module resolution）与工作区依赖链接修复；
2. 公共入口导出（entrypoint exports / crate re-exports / FFI 符号导出）修复；
3. 内部相对路径、打包资源路径或跨端构建产物引用修复。

### 3.4 单次落盘、反复检索日志分析法

对耗时较长的测试套件，遵循“**抓一次全量日志，本地反复切片分析**”原则，严禁每换一个关键字就重跑一次测试：

```powershell
# 1. 将 stdout 与 stderr 合并落盘（PowerShell 5.1 使用 *> 或 2>&1 | Out-File）
$logFile = "$env:TEMP\mio-test-output.log"
& <你的对齐 CI 测试命令> *> $logFile
$exitCode = $LASTEXITCODE
Write-Host "ExitCode = $exitCode"

# 2. 对同一份日志多次精准检索
Select-String -Path $logFile -Pattern '●|FAILED|panicked at'
Select-String -Path $logFile -Pattern 'Error:|AssertionError|thread .* panicked' -Context 0,5
Get-Content -Path $logFile -Tail 20
```
