import type { HostDirectoryListing, HostDirectoryRoots } from "./configTypes";

function isTauriRuntime(): boolean {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
}

/**
 * 本机桌面壳直读目录桥（仅当连接本机 127.0.0.1/localhost 且后端内核未实现 `/workenvs/fs/*` 时启用）。
 */
export async function invokeLocalHostRoots(): Promise<HostDirectoryRoots | null> {
  if (!isTauriRuntime()) return null;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    return await invoke<HostDirectoryRoots>("host_fs_roots");
  } catch {
    return null;
  }
}

export async function invokeLocalHostDirs(
  path: string,
  includeFiles: boolean,
): Promise<HostDirectoryListing | null> {
  if (!isTauriRuntime()) return null;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    return await invoke<HostDirectoryListing>("host_fs_dirs", {
      path,
      includeFiles,
    });
  } catch {
    return null;
  }
}

export async function invokeLocalHostMkdir(
  parentPath: string,
  name: string,
): Promise<string | null> {
  if (!isTauriRuntime()) return null;
  const { invoke } = await import("@tauri-apps/api/core");
  return await invoke<string>("host_fs_mkdir", { parentPath, name });
}
