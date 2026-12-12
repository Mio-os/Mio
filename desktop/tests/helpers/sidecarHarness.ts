import { spawn, type ChildProcess } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { HttpMioClient } from "@/api/httpMioClient";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DESKTOP_ROOT = path.resolve(__dirname, "..", "..");
const REPO_ROOT = path.resolve(DESKTOP_ROOT, "..");
const SIDECAR_BIN = path.join(
  REPO_ROOT,
  "out",
  "sidecar",
  process.platform === "win32"
    ? "mio-server-rs-x86_64-pc-windows-msvc.exe"
    : "mio-server-rs",
);

export interface RealSidecarInstance {
  baseUrl: string;
  token: string;
  nodeId: string;
  dataDir: string;
  client: HttpMioClient;
  stop: () => Promise<void>;
}

export function isRealSidecarAvailable(): boolean {
  return fs.existsSync(SIDECAR_BIN);
}

/**
 * 在临时数据目录拉起真实 `mio-server-rs` Sidecar 进程，返回直连该真实内核的 `HttpMioClient`。
 * 纯后台无窗口运行，结束后自动强杀进程并清理临时目录。
 */
export async function startRealSidecar(): Promise<RealSidecarInstance> {
  if (!isRealSidecarAvailable()) {
    throw new Error(`未找到本地 Sidecar 二进制：${SIDECAR_BIN}`);
  }

  const cacheRoot = path.join(DESKTOP_ROOT, "node_modules", ".cache", "vitest-sidecar");
  fs.mkdirSync(cacheRoot, { recursive: true });
  const dataDir = fs.mkdtempSync(path.join(cacheRoot, "run-"));
  const token = `test-tok-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  let child: ChildProcess | null = null;

  try {
    const ready = await new Promise<{ baseUrl: string; nodeId: string }>((resolve, reject) => {
      const proc = spawn(
        SIDECAR_BIN,
        [
          "--host",
          "127.0.0.1",
          "--port",
          "0",
          "--token",
          token,
          "--data-dir",
          dataDir,
          "--name",
          "DesktopTestNode",
          "--ready-json",
        ],
        {
          stdio: ["ignore", "pipe", "pipe"],
          windowsHide: true,
        },
      );
      child = proc;

      let stdoutBuf = "";
      let stderrBuf = "";
      const timer = setTimeout(() => {
        proc.kill();
        reject(new Error(`Sidecar 启动超时 (stderr: ${stderrBuf.slice(-400)})`));
      }, 10_000);

      proc.stdout?.on("data", (chunk: Buffer) => {
        stdoutBuf += chunk.toString("utf8");
        const lines = stdoutBuf.split(/\r?\n/);
        for (const line of lines) {
          if (line.startsWith("MIO_READY ")) {
            clearTimeout(timer);
            try {
              const info = JSON.parse(line.slice("MIO_READY ".length)) as {
                baseUrl: string;
                nodeId: string;
              };
              resolve(info);
            } catch (err) {
              reject(err);
            }
            return;
          }
        }
      });

      proc.stderr?.on("data", (chunk: Buffer) => {
        stderrBuf += chunk.toString("utf8");
      });

      proc.once("error", (err) => {
        clearTimeout(timer);
        reject(err);
      });

      proc.once("exit", (code) => {
        clearTimeout(timer);
        reject(new Error(`Sidecar 提前退出 code=${code}, stderr=${stderrBuf.slice(-400)}`));
      });
    });

    const client = new HttpMioClient(ready.baseUrl, token);

    return {
      baseUrl: ready.baseUrl,
      token,
      nodeId: ready.nodeId,
      dataDir,
      client,
      async stop() {
        if (child && !child.killed) {
          await new Promise<void>((resolve) => {
            const p = child!;
            const killTimer = setTimeout(resolve, 2_000);
            p.once("exit", () => {
              clearTimeout(killTimer);
              resolve();
            });
            p.kill();
          });
        }
        try {
          fs.rmSync(dataDir, { recursive: true, force: true });
        } catch {
          // Windows 文件句柄延迟释放时容错忽略
        }
      },
    };
  } catch (err) {
    if (child) (child as ChildProcess).kill();
    try {
      fs.rmSync(dataDir, { recursive: true, force: true });
    } catch {
      // ignore
    }
    throw err;
  }
}
