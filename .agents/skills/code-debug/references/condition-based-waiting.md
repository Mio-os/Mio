# 条件等待替代固定延时（Condition-Based Waiting）

偶发失败的异步测试 90% 源自用固定 `sleep`/`setTimeout` 赌时序。**铁律：永远等待真实业务条件成立（带明确超时与诊断信息），绝不盲目 `sleep`。**

## 各端标准等待模式

- **Desktop / TypeScript（Vitest）**：优先用 Testing Library `waitFor(...)`；非 DOM 状态用通用条件轮询：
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
- **Rust（Tokio）**：用 `tokio::sync::Notify` / `oneshot` / `watch` 通道配合 `tokio::time::timeout`，避免裸 `tokio::time::sleep`。
- **Android（纯 JVM 协程 / Robolectric Compose）**：
  - 纯 JVM 协程用 `CompletableDeferred` / `StateFlow.first { ... }` / `withTimeout`，回调内必 `try/catch` 调 `completeExceptionally(t)` 防止异常被吞成超时；
  - **Robolectric Compose 主线程防死锁与 `Dispatchers.Default` 竞态标准模板**直接查阅 [android-testing.md](../../../rules/android-testing.md)（单源维护，此处不复述）。

## 唯一允许固定延时的例外

仅当测试**明确验证“经过 N 毫秒防抖/定时周期后仍未触发某事件”**时，才允许先条件等待至初始稳态，再等待有明确文档说明的窗口期。
