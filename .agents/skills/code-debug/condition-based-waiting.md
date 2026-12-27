# 条件等待替代固定延时（Condition-Based Waiting）

偶发失败的异步测试（Flaky Tests）90% 源自用固定 `sleep` / `setTimeout` 赌时序：机器一卡就超时失败，设太长又拖慢全套测试。**铁律：永远等待真正关心的业务条件成立，绝不靠盲目 `sleep` 赌运气。**

## 原则与对照

- ❌ `await sleep(300)` / `Thread.sleep(500)` —— 依赖机器速度，脆弱且慢；
- ✅ 轮询或订阅真实目标条件（带明确超时与失败诊断信息），条件一满足立刻返回。

## Mio 各端实现参考

- **Desktop / TypeScript（Vitest）**：优先使用 Testing Library `waitFor(...)`；对非 DOM 异步事件/状态使用通用条件轮询（超时后附带明确诊断）：
  ```ts
  async function waitForCondition<T>(
    check: () => T | undefined | null | false,
    description: string,
    timeoutMs = 5000,
    intervalMs = 10,
  ): Promise<T> {
    const deadline = Date.now() + timeoutMs;
    while (true) {
      const value = check();
      if (value) return value;
      if (Date.now() >= deadline) throw new Error(`等待超时(${timeoutMs}ms): ${description}`);
      await new Promise((r) => setTimeout(r, intervalMs));
    }
  }
  ```
- **Rust（Tokio 异步测试）**：优先用 `tokio::sync::Notify` / `oneshot` / `watch` 通道或 `tokio::time::timeout` 包裹条件等待，避免裸 `tokio::time::sleep`。
- **Android（Kotlin Coroutines / Robolectric Compose）**：使用 `CompletableDeferred`、`StateFlow.first { ... }`、`withTimeout`、以及 Compose `waitUntil { ... }` / `waitForIdle()` 控制挂起与竞态点。

## 唯一允许固定延时的例外

仅当测试**明确验证“经过 N 毫秒防抖/定时周期后仍未触发某事件”**时，才可以先用条件等待等到初始稳态，再等待一个有明确文档说明的窗口期，绝不能凭空拍一个魔数。
