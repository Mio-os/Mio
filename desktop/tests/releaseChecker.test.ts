import { describe, expect, it } from "vitest";
import {
  MIO_CHANGELOG_URL,
  MIO_RELEASES_URL,
  checkMioReleaseUpdate,
  compareSemver,
  formatReleaseBytes,
} from "@/api/releaseChecker";

const SAMPLE_MANIFEST = {
  schemaVersion: 1,
  updatedAt: "2026-12-22T08:00:00Z",
  channel: "beta",
  highlights: ["升级 Rust 本地真核", "支持历史版本归档"],
  artifacts: {
    windows: {
      platform: "windows",
      label: "Windows 绿色便携版",
      arch: "Windows x64",
      version: "0.2.0",
      fileName: "Mio-Portable-0.2.0-win-x64.zip",
      objectKey: "windows/0.2.0/12345678/Mio-Portable-0.2.0-win-x64.zip",
      sizeBytes: 12 * 1024 * 1024,
      sha256: "a".repeat(64),
      publishedAt: "2026-12-22T08:00:00Z",
      minSystem: "Windows 10 / 11 (64 位)",
      downloadPath: "/download/files/windows/0.2.0/12345678/Mio-Portable-0.2.0-win-x64.zip",
    },
  },
};

describe("Desktop release update checker", () => {
  it("compares SemVer versions including prerelease tags accurately", () => {
    expect(compareSemver("0.2.0", "0.1.0")).toBeGreaterThan(0);
    expect(compareSemver("v0.1.0", "0.1.0")).toBe(0);
    expect(compareSemver("0.0.1-beta.1", "0.0.1")).toBeLessThan(0);
    expect(compareSemver("0.0.1-beta.10", "0.0.1-beta.2")).toBeGreaterThan(0);
    expect(compareSemver("0.0.1-rc.1", "0.0.1-beta.9")).toBeGreaterThan(0);
    expect(compareSemver("1.0.0", "0.99.99")).toBeGreaterThan(0);
  });

  it("detects when a newer version is available and when already up to date", async () => {
    const fakeFetch: typeof fetch = async (input) => {
      expect(String(input)).toBe(MIO_RELEASES_URL);
      return new Response(JSON.stringify(SAMPLE_MANIFEST), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    };

    const available = await checkMioReleaseUpdate("0.1.0", "windows", fakeFetch);
    expect(available.status).toBe("update_available");
    expect(available.latestVersion).toBe("0.2.0");
    expect(available.downloadUrl).toBe("https://mio.minestars.cn/download/latest/windows");
    expect(available.changelogUrl).toBe(MIO_CHANGELOG_URL);
    expect(formatReleaseBytes(available.artifact.sizeBytes)).toBe("12.0 MB");

    const current = await checkMioReleaseUpdate("0.2.0", "windows", fakeFetch);
    expect(current.status).toBe("up_to_date");
  });

  it("throws explicit errors on HTTP failures or missing platform entries", async () => {
    const errFetch: typeof fetch = async () => new Response("server error", { status: 503 });
    await expect(checkMioReleaseUpdate("0.1.0", "windows", errFetch)).rejects.toThrow("HTTP 503");

    const okFetch: typeof fetch = async () =>
      new Response(JSON.stringify(SAMPLE_MANIFEST), { status: 200 });
    await expect(checkMioReleaseUpdate("0.1.0", "android", okFetch)).rejects.toThrow("暂未发布 android");
  });
});
