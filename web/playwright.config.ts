import { defineConfig } from "@playwright/test";
import { STORAGE_STATE, TEST_PASSWORD, TEST_SESSION_SECRET } from "./tests/global-setup";

/**
 * Browser tests and screenshot capture use the production build so they can
 * exercise the service worker.
 */
/**
 * Specs the non-Chromium engines run. Round 3 ran four; Round 4 widens to every
 * spec except those that depend on Chromium-only behaviour (see below) so that
 * "smoke" is no longer the whole story. A spec is excluded only with a reason.
 */
const CROSS_ENGINE = new RegExp(
  "(?:" + [
    "compatibility", "speech-fallback", "logout-flow", "runtime-failures",
    "learning-flows", "smoke", "async-draft", "ai-disclosure", "lifecycle-regressions", "offline-start", "sw-update", "session-reconnect", "sw-denial", "roleplay-scroll",
  ].join("|") + ")\\.spec\\.ts"
);

export default defineConfig({
  testDir: "./tests",
  testMatch: "**/*.spec.ts",
  snapshotPathTemplate: "{testDir}/../../docs/screenshots/web/{arg}{ext}",
  reporter: process.env.CI
    ? [["line"], ["html", { outputFolder: "playwright-report", open: "never" }]]
    : "line",
  timeout: 60_000,
  // Signs in once, so the suite exercises the app rather than the login screen.
  globalSetup: "./tests/global-setup.ts",
  use: {
    baseURL: "http://localhost:3200",
    // Keep a trace of any failure, so an intermittent one (NF-005) leaves evidence.
    trace: "retain-on-failure",
    storageState: STORAGE_STATE,
  },
  webServer: {
    command: process.env.CI
      ? "npx next start -H 127.0.0.1 -p 3200"
      : "npm run build && npx next start -H 127.0.0.1 -p 3200",
    url: "http://localhost:3200",
    // Start a fresh server to avoid testing a stale build.
    reuseExistingServer: false,
    timeout: 180_000,
    // The gate is real in the smoke run: the server checks this signature.
    env: {
      SITE_PASSWORD: TEST_PASSWORD,
      SESSION_SECRET: TEST_SESSION_SECRET,
      DEUTSCHFLOW_LOCAL_AUTH: "1",
      UPSTASH_REDIS_REST_URL: "",
      UPSTASH_REDIS_REST_TOKEN: "",
      REDIS_REST_URL: "",
      REDIS_REST_TOKEN: "",
      KV_REST_API_URL: "",
      KV_REST_API_TOKEN: "",
    },
  },
  projects: [
    { name: "chromium", use: { browserName: "chromium" } },
    {
      name: "firefox",
      testMatch: CROSS_ENGINE,
      use: { browserName: "firefox" },
      dependencies: ["chromium"],
    },
    {
      name: "webkit",
      testMatch: CROSS_ENGINE,
      use: { browserName: "webkit" },
      dependencies: ["chromium"],
    },
    // Portfolio screenshots: synthetic data, run on purpose with `npm run screenshots`.
    // CI names its projects, so this one never runs there.
    {
      name: "portfolio",
      testDir: "./tests/portfolio",
      testMatch: /capture\.portfolio\.ts/,
      use: { browserName: "chromium" },
    },
  ],
});
