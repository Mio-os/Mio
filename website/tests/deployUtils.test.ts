import { describe, expect, it } from "vitest";
import { assetHash, buildStaticHeaders, mimeFor } from "../scripts/deploy-utils.mjs";

describe("Cloudflare Static Assets deploy helpers", () => {
  it("assigns explicit MIME types for web bundles and icons", () => {
    expect(mimeFor("/index.html")).toBe("text/html; charset=utf-8");
    expect(mimeFor("/assets/app.js")).toBe("application/javascript; charset=utf-8");
    expect(mimeFor("/assets/app.css")).toBe("text/css; charset=utf-8");
    expect(mimeFor("/favicon.png")).toBe("image/png");
    expect(mimeFor("/fonts/manrope-latin.woff2")).toBe("font/woff2");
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
});
