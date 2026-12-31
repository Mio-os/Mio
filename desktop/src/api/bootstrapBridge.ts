import { getShellCapabilities } from "./capabilities";

export interface NativeBootstrapContext {
  appVersion: string;
  buildHash: string;
  nativeColdReason: string | null;
  portableMode: boolean;
  prunedOnBoot: boolean;
  autoStartLocalSidecar: boolean;
}

export interface MarkBootstrapCompletePayload {
  assetFingerprint: string;
  runtimeFingerprint: string;
  schemaVersion: number;
}

/** 读取 Tauri 原生冷/热启动上下文；纯浏览器 Web 模式下安全返回 `null`，绝不加载 `@tauri-apps/api`。 */
export async function getNativeBootstrapContext(): Promise<NativeBootstrapContext | null> {
  if (!getShellCapabilities().isTauri) return null;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    return await invoke<NativeBootstrapContext>("bootstrap_get_context");
  } catch (err) {
    console.warn("[bootstrapBridge] bootstrap_get_context 失败:", err);
    return null;
  }
}

/** 通知 Tauri 原生层前端冷启动预热已完成并落盘指纹与 Tier-2 sentinel。 */
export async function markNativeBootstrapComplete(
  payload: MarkBootstrapCompletePayload,
): Promise<void> {
  if (!getShellCapabilities().isTauri) return;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    await invoke("bootstrap_mark_complete", {
      assetFingerprint: payload.assetFingerprint,
      runtimeFingerprint: payload.runtimeFingerprint,
      schemaVersion: payload.schemaVersion,
    });
  } catch (err) {
    console.warn("[bootstrapBridge] bootstrap_mark_complete 失败:", err);
  }
}

/** 稳定窗口期到达后通知原生层清除 `boot_in_progress` 并归零早崩计数。 */
export async function markNativeBootstrapHealthy(): Promise<void> {
  if (!getShellCapabilities().isTauri) return;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    await invoke("bootstrap_mark_healthy");
  } catch (err) {
    console.warn("[bootstrapBridge] bootstrap_mark_healthy 失败:", err);
  }
}

/** 同步“下次启动是否并行预拉起本机 Rust Sidecar”偏好至原生引导状态文件。 */
export async function syncAutoStartLocalSidecar(enabled: boolean): Promise<void> {
  if (!getShellCapabilities().isTauri) return;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    await invoke("bootstrap_set_auto_sidecar", { enabled });
  } catch (err) {
    console.warn("[bootstrapBridge] bootstrap_set_auto_sidecar 失败:", err);
  }
}
