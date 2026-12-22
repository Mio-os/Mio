import { describe, expect, it } from "vitest";
import { assetHash, buildStaticHeaders, mimeFor } from "../scripts/deploy-utils.mjs";
import { buildNextHistory } from "../scripts/release-history.mjs";

describe("Cloudflare Static Assets deploy helpers", () => {
  it("assigns explicit MIME types for web bundles, icons, and sitemaps", () => {
    expect(mimeFor("/index.html")).toBe("text/html; charset=utf-8");
    expect(mimeFor("/assets/app.js")).toBe("application/javascript; charset=utf-8");
    expect(mimeFor("/assets/app.css")).toBe("text/css; charset=utf-8");
    expect(mimeFor("/favicon.png")).toBe("image/png");
    expect(mimeFor("/fonts/manrope-latin.woff2")).toBe("font/woff2");
    expect(mimeFor("/sitemap.xml")).toBe("application/xml; charset=utf-8");
  });

  it("incorporates MIME type into 32-hex dedup hash so fixing MIME invalidates old cache", () => {
    const sample = new TextEncoder().encode("console.log('mio');");
    const hJs = assetHash(sample, "application/javascript; charset=utf-8");
    const hText = assetHash(sample, "text/plain; charset=utf-8");
    expect(hJs).toMatch(/^[0-9a-f]{32}$/);
    expect(hJs).not.toBe(hText);
  });

  it("emits security headers and immutable cache policy for hashed assets", () => {
    const headers = buildStaticHeaders();
    expect(headers).toContain("X-Content-Type-Options: nosniff");
    expect(headers).toContain("/assets/*");
    expect(headers).toContain("/fonts/*");
    expect(headers).toContain("immutable");
  });

  it("archives superseded releases into history without duplicating identical publishes", () => {
    const prev = {
      updatedAt: "2026-12-21T15:00:00Z",
      channel: "beta" as const,
      highlights: ["首版"],
      artifacts: {
        windows: {
          platform: "windows" as const,
          label: "Windows 绿色便携版",
          arch: "Windows x64",
          version: "0.1.0",
          fileName: "Mio-Portable-0.1.0-win-x64.zip",
          objectKey: "windows/0.1.0/aaaaaaaa/Mio-Portable-0.1.0-win-x64.zip",
          sizeBytes: 1024,
          sha256: "a".repeat(64),
          publishedAt: "2026-12-21T15:00:00Z",
          minSystem: "Windows 10+",
          downloadPath: "/download/files/windows/0.1.0/aaaaaaaa/Mio-Portable-0.1.0-win-x64.zip",
        },
      },
      history: [],
    };
    const same = buildNextHistory(prev, prev.artifacts);
    expect(same).toHaveLength(0);

    const next = buildNextHistory(prev, {
      windows: { version: "0.2.0", sha256: "b".repeat(64) },
    });
    expect(next).toHaveLength(1);
    expect(next[0]?.artifacts.windows?.version).toBe("0.1.0");
  });
});
