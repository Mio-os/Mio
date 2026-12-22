/**
 * Cloudflare CLI (`cf`) Worker declaration for Mio official website (`mio.minestars.cn`).
 * Uses Workers Static Assets (`dist/`) + dedicated R2 bucket (`mio-releases`).
 * Secret `RELEASE_PUBLISH_TOKEN` is provisioned separately via Cloudflare Secrets, never committed.
 */
export const cloudflareConfig = {
  worker: {
    name: "mio-website",
    main: "./worker/index.ts",
    compatibilityDate: "2026-12-22",
    compatibilityFlags: ["nodejs_compat"],
    assets: {
      directory: "./dist",
      binding: "ASSETS",
      htmlHandling: "auto-trailing-slash",
      notFoundHandling: "404-page",
      runWorkerFirst: ["/api/*", "/download/*"],
    },
    r2Buckets: [
      {
        binding: "RELEASES_BUCKET",
        bucketName: "mio-releases",
      },
    ],
    d1Databases: [
      {
        binding: "STATS_DB",
        databaseName: "mio-site-stats",
        databaseId: "4b7a0465-579f-4101-bcc8-21c901715145",
      },
    ],
    customDomains: ["mio.minestars.cn"],
    observability: {
      enabled: true,
      logs: { enabled: true, headSamplingRate: 1 },
      traces: { enabled: true, headSamplingRate: 0.1 },
    },
  },
} as const;

export default cloudflareConfig;
