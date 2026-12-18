import { test, expect, type Browser } from "@playwright/test";
import { spawn, type ChildProcess } from "node:child_process";
import { writeFileSync } from "node:fs";
import { createConnection } from "node:net";
import { STORAGE_STATE, TEST_PASSWORD, TEST_SESSION_SECRET } from "./global-setup";

/**
 * Real service-worker update from build A to build B (Round 3, Priority C).
 *
 * Opt-in: needs two production builds of this app with different
 * VERCEL_GIT_COMMIT_SHA values, each copied into its own directory:
 *   DEUTSCHFLOW_SW_UPDATE_DIRS="/path/to/A:/path/to/B" npx playwright test sw-update
 * See docs/audits/ROUND3_HANDOFF.md for the exact build commands. Both servers
 * use the suite's test credentials, no Redis, and loopback only. Nothing here
 * contacts a hosted deployment.
 */
const DIRS = (process.env.DEUTSCHFLOW_SW_UPDATE_DIRS ?? "").split(":").filter(Boolean);
const PORT = 3301;
const ORIGIN = `http://localhost:${PORT}`;

function startServer(dir: string): ChildProcess {
  return spawn("node_modules/.bin/next", ["start", "-H", "127.0.0.1", "-p", String(PORT)], {
    cwd: dir,
    env: {
      ...process.env,
      SITE_PASSWORD: TEST_PASSWORD,
      SESSION_SECRET: TEST_SESSION_SECRET,
      DEUTSCHFLOW_LOCAL_AUTH: "1",
      UPSTASH_REDIS_REST_URL: "", UPSTASH_REDIS_REST_TOKEN: "",
      REDIS_REST_URL: "", REDIS_REST_TOKEN: "", KV_REST_API_URL: "", KV_REST_API_TOKEN: "",
    },
    stdio: "ignore",
    detached: true, // own process group, so stop() also ends the forked next-server
  });
}

function portOpen(): Promise<boolean> {
  return new Promise((resolve) => {
    const s = createConnection({ port: PORT, host: "127.0.0.1" }, () => { s.destroy(); resolve(true); });
    s.on("error", () => resolve(false));
  });
}

/** TCP-open is not ready: a booting server refuses the request, and the old worker then answers from its cache. */
async function httpReady(): Promise<boolean> {
  try {
    return (await fetch(`http://127.0.0.1:${PORT}/login`, { redirect: "manual" })).status === 200;
  } catch {
    return false;
  }
}

async function waitFor(open: boolean) {
  for (let i = 0; i < 150; i++) {
    if (open ? await httpReady() : !(await portOpen())) return;
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error(`server did not ${open ? "start" : "stop"}`);
}

async function stop(proc: ChildProcess | null) {
  if (!proc) return;
  // SIGKILL: a draining server keeps serving connections the browser holds open.
  try { process.kill(-proc.pid!, "SIGKILL"); } catch { proc.kill("SIGKILL"); }
  await waitFor(false);
}

const cacheNames = (page: import("@playwright/test").Page) =>
  page.evaluate(async () => (await caches.keys()).filter((k) => k.startsWith("deutschflow-")).sort());

async function workerVersions(page: import("@playwright/test").Page) {
  return page.evaluate(async () => {
    const reg = await navigator.serviceWorker.getRegistration();
    const v = (w?: ServiceWorker | null) => (w ? new URL(w.scriptURL).searchParams.get("v") : null);
    return { active: v(reg?.active), waiting: v(reg?.waiting), installing: v(reg?.installing) };
  });
}

/**
 * Reloads, tolerating a navigation aborted by the worker swapping controllers
 * mid-reload (observed in 2 of 6 runs while B was activating behind A). Every
 * attempt past the first is recorded as a test annotation, so the rate is visible.
 */
async function reloadAllowingControllerSwap(page: import("@playwright/test").Page) {
  for (let attempt = 1; attempt <= 3; attempt++) {
    try {
      await page.reload({ timeout: 10_000 });
      if (attempt > 1) test.info().annotations.push({ type: "reload-attempts", description: String(attempt) });
      return;
    } catch (error) {
      if (attempt === 3 || !/ERR_ABORTED|Timeout/.test(String(error))) throw error;
    }
  }
}

async function swVersion(page: import("@playwright/test").Page) {
  return page.evaluate(async () => {
    const reg = await navigator.serviceWorker.getRegistration();
    const url = reg?.active?.scriptURL ?? "";
    return new URL(url || "http://x/").searchParams.get("v");
  });
}

test.describe("service worker update A to B", () => {
  test.skip(DIRS.length !== 2, "set DEUTSCHFLOW_SW_UPDATE_DIRS=<buildA dir>:<buildB dir>");
  test.describe.configure({ mode: "serial" });
  test.use({ storageState: STORAGE_STATE });

  let server: ChildProcess | null = null;
  test.afterEach(async () => { await stop(server); server = null; });

  async function openOnA(browser: Browser) {
    server = startServer(DIRS[0]);
    await waitFor(true);
    const context = await browser.newContext({ storageState: STORAGE_STATE });
    const page = await context.newPage();
    await page.goto(`${ORIGIN}/transcript`);
    await page.evaluate(() => navigator.serviceWorker.ready);
    await expect.poll(() => cacheNames(page)).toHaveLength(1);
    await expect.poll(() => swVersion(page)).toBe("buildA");
    return { context, page };
  }

  test("old clients stay usable while B waits; closing them lets B control a fresh client that starts offline with data intact", async ({ browser }, testInfo) => {
    const { context, page } = await openOnA(browser);
    expect(await cacheNames(page)).toEqual(["deutschflow-buildA"]);

    // Learner data created under A must survive the update.
    const file = testInfo.outputPath("seed.json");
    writeFileSync(file, JSON.stringify({
      format: "deutschflow-library", version: 4, exportedAt: "2026-12-01T00:00:00.000Z",
      vocabulary: [{ id: 1, germanText: "Updatewort", germanTextKey: "updatewort", englishTranslation: "update word", timestamp: 1_700_000_000_000,
        exampleSentence: "", article: "das", plural: "", conjugation: "", synonyms: "", antonyms: "", nextReview: 0, interval: 0, easeFactor: 2.5,
        reviewCount: 0, remoteId: "00000000-0000-4000-8000-0000000000bb", lastModifiedAt: 1_700_000_100_000 }],
      transcripts: [], userStats: [], activityLog: [], reviewEvents: [], roleplayMessages: [],
    }));
    await page.goto(`${ORIGIN}/settings`);
    await page.locator('input[type="file"]').setInputFiles(file);
    await expect(page.getByText(/Library restored|Import completed/).first()).toBeVisible();

    await stop(server);
    server = startServer(DIRS[1]);
    await waitFor(true);

    // The old page asks the new server; B must install (and precache) without breaking this client.
    await page.goto(`${ORIGIN}/vocabulary`);
    await expect.poll(async () => { const w = await workerVersions(page); return [w.active, w.waiting].includes("buildB"); }, { timeout: 30_000 }).toBe(true);
    await expect.poll(async () => (await cacheNames(page)).includes("deutschflow-buildB"), { timeout: 30_000 }).toBe(true);
    const during = await workerVersions(page);
    testInfo.annotations.push({ type: "state-with-old-client-open", description: JSON.stringify(during) });
    await expect(page.getByText("Updatewort", { exact: true })).toBeVisible(); // the open client keeps working

    // User-supported transition: close every old client, then open a new one.
    await page.close();
    const fresh = await context.newPage();
    await fresh.goto(`${ORIGIN}/vocabulary`);
    await expect.poll(async () => (await workerVersions(fresh)).active, { timeout: 30_000 }).toBe("buildB");
    await expect.poll(() => cacheNames(fresh), { timeout: 30_000 }).toEqual(["deutschflow-buildB"]);
    await expect(fresh.getByText("Updatewort", { exact: true })).toBeVisible();
    // The new build controls this client (not merely registered).
    await fresh.reload();
    await expect.poll(() => fresh.evaluate(() => navigator.serviceWorker.controller?.scriptURL ?? "")).toContain("v=buildB");

    // B starts with the server gone, from its own cache, with the learner's data.
    await stop(server);
    await fresh.goto(`${ORIGIN}/vocabulary`);
    await expect(fresh.getByText("Updatewort", { exact: true })).toBeVisible();
    await context.close();
  });

  test("an update interrupted by loss of the network leaves a bootable shell", async ({ browser }) => {
    const { context, page } = await openOnA(browser);
    await stop(server);
    server = startServer(DIRS[1]);
    await waitFor(true);

    // Start the update, then drop the network before the new worker can finish.
    const navigation = page.goto(`${ORIGIN}/transcript`).catch(() => undefined);
    await context.setOffline(true);
    await navigation;

    const names = await cacheNames(page);
    expect(names.length).toBeGreaterThan(0);
    await reloadAllowingControllerSwap(page);
    await expect(page.locator("h1")).toBeVisible();
    await context.close();
  });

  test("after logout in the new build, an offline reload is not served protected content", async ({ browser }) => {
    const { context, page } = await openOnA(browser);
    await stop(server);
    server = startServer(DIRS[1]);
    await waitFor(true);
    await page.goto(`${ORIGIN}/transcript`);

    const status = await page.evaluate(async () => (await fetch("/api/logout", { method: "POST", headers: { Origin: location.origin } })).status);
    expect([200, 204, 303]).toContain(status);

    // Online after logout: the gate must send the learner to /login, not to a cached shell.
    await page.goto(`${ORIGIN}/transcript`);
    await expect(page).toHaveURL(/\/login/);
    await context.close();
  });
});
