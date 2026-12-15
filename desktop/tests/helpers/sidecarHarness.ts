import { spawn, type ChildProcess } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { HttpMioClient } from "@/api/httpMioClient";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DESKTOP_ROOT = path.resolve(__dirname, "..", "..");
const REPO_ROOT = path.resolve(DESKTOP_ROOT, "..");

function resolveNewestSidecarBin(): string | null {
  const override = process.env.MIO_SIDECAR_BIN?.trim();
  if (override && fs.existsSync(override)) {
    return override;
  }
  const exe = process.platform === "win32" ? "mio-server-rs.exe" : "mio-server-rs";
  const sidecarName =
    process.platform === "win32"
      ? "mio-server-rs-x86_64-pc-windows-msvc.exe"
      : "mio-server-rs";
  const targetDir = process.env.CARGO_TARGET_DIR?.trim();
  const candidates = [
    ...(targetDir ? [path.join(targetDir, "debug", exe), path.join(targetDir, "release", exe)] : []),
    path.join(REPO_ROOT, "core-rs", "target", "debug", exe),
    path.join(REPO_ROOT, "core-rs", "target", "release", exe),
    path.join(REPO_ROOT, "out", "sidecar", sidecarName),
  ];

  let bestPath: string | null = null;
  let bestMtime = -1;
  for (const candidate of candidates) {
    try {
      const stat = fs.statSync(candidate);
      if (stat.isFile() && stat.mtimeMs > bestMtime) {
        bestMtime = stat.mtimeMs;
        bestPath = candidate;
      }
    } catch {
      // candidate absent
    }
  }
  return bestPath;
}

export interface RealSidecarInstance {
  baseUrl: string;
  token: string;
  nodeId: string;
  dataDir: string;
  client: HttpMioClient;
  stop: () => Promise<void>;
}

export function isRealSidecarAvailable(): boolean {
  return resolveNewestSidecarBin() !== null;
}

/**
 * 在临时数据目录拉起最新编译的真实 `mio-server-rs` Sidecar 进程，返回直连该真实内核的 `HttpMioClient`。
 * 优先选择最新修改时间的二进制（避免跑在过期旧包上）；纯后台无窗口运行，结束后自动强杀进程并清理临时目录。
 */
export async function startRealSidecar(): Promise<RealSidecarInstance> {
  const sidecarBin = resolveNewestSidecarBin();
  if (!sidecarBin) {
    throw new Error("未找到本地 mio-server-rs 二进制（请先编译 core-rs 或设置 MIO_SIDECAR_BIN）");
  }

  const cacheRoot = path.join(DESKTOP_ROOT, "node_modules", ".cache", "vitest-sidecar");
  fs.mkdirSync(cacheRoot, { recursive: true });
  const dataDir = fs.mkdtempSync(path.join(cacheRoot, "run-"));
  const token = `test-tok-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  let child: ChildProcess | null = null;

  try {
    const ready = await new Promise<{ baseUrl: string; nodeId: string }>((resolve, reject) => {
      const proc = spawn(
        sidecarBin,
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
