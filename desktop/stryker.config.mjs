// StrykerJS mutation testing configuration for Mio Desktop (Vitest 5.1.2 + Windows tuned)
// Note: NEVER pass --logLevel debug (Stryker #6258 circular JSON bug on Vitest 5).
/** @type {import('@stryker-mutator/api/core').PartialStrykerOptions} */
export default {
  packageManager: "pnpm",
  plugins: ["@stryker-mutator/vitest-runner"],
  testRunner: "vitest",
  vitest: {
    configFile: "vitest.config.ts",
  },
  tempDirName: ".stmp",
  concurrency: 2,
  incremental: true,
  incrementalFile: ".stryker-incremental.json",
  logLevel: "info",
  reporters: ["json", "clear-text"],
  jsonReporter: {
    fileName: "reports/mutation/mutation.json",
  },
  mutate: [
    "src/features/chat/timeline/turnGrouping.ts",
    "src/api/partPatch.ts",
    "src/api/capabilities.ts",
    "!src/**/*.test.{ts,tsx}",
    "!src/api/generated/**",
  ],
  timeoutMS: 20000,
  timeoutFactor: 2.5,
  thresholds: {
    high: 80,
    low: 60,
    break: null,
  },
};
