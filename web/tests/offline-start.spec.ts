import { test, expect } from "@playwright/test";
import { writeFileSync } from "node:fs";
import { STORAGE_STATE } from "./global-setup";
import { TestServer } from "./helpers/next-server";

/**
 * Real offline start on every engine (Round 4): the server is stopped, not the
 * browser's network emulated. After one online visit the app must start from the
 * worker's cache, and learner data saved earlier must still be there.
 */
// One server per worker: engines run in parallel, and a shared port let one engine's
// stop() take the server from another that was mid-test.
let server: TestServer;
test.describe.configure({ mode: "serial" });
test.beforeAll(async () => {
  // Playwright exports the worker slot to the worker process.
  server = new TestServer(process.cwd(), 3310 + Number(process.env.TEST_PARALLEL_INDEX ?? 0));
  await server.start();
});
test.afterAll(() => server.stop());

const archive = {
  format: "deutschflow-library", version: 4, exportedAt: "2026-12-01T00:00:00.000Z",
  vocabulary: [{
    id: 1, germanText: "Offlinewort", germanTextKey: "offlinewort", englishTranslation: "offline word", timestamp: 1_700_000_000_000,
    exampleSentence: "", article: "das", plural: "", conjugation: "", synonyms: "", antonyms: "", nextReview: 0, interval: 0,
    easeFactor: 2.5, reviewCount: 0, remoteId: "00000000-0000-4000-8000-0000000000aa", lastModifiedAt: 1_700_000_100_000,
  }],
  transcripts: [], userStats: [], activityLog: [], reviewEvents: [], roleplayMessages: [],
};

test("every route's scripts are cached by install, not only those loaded under worker control", async ({ browser }) => {
  const context = await browser.newContext({ storageState: STORAGE_STATE });
  const page = await context.newPage();
  // Only /transcript is ever opened. Whether /vocabulary's own scripts are cached must
  // not depend on the worker already controlling a page that loaded them.
  await page.goto(`${server.origin}/transcript`);
  await expect.poll(() => page.evaluate(async () => (await caches.keys()).some((k) => k.startsWith("deutschflow-"))), { timeout: 20_000 }).toBe(true);
  const missing = await expect.poll(async () => page.evaluate(async () => {
    const html = await (await fetch("/vocabulary", { cache: "no-store" })).text();
    const urls = [...new Set(html.match(/\/_next\/static\/[A-Za-z0-9_\-./%~@]+\.js/g) ?? [])];
    const cache = await caches.open((await caches.keys()).find((k) => k.startsWith("deutschflow-"))!);
    const absent: string[] = [];
    for (const u of urls) if (!(await cache.match(u))) absent.push(u);
    return { total: urls.length, absent };
  }), { timeout: 20_000 }).toMatchObject({ absent: [] });
  void missing;
  await context.close();
});

test("the app starts and shows saved data with the server gone", async ({ browser }, testInfo) => {
  const context = await browser.newContext({ storageState: STORAGE_STATE });
  const page = await context.newPage();
  const file = testInfo.outputPath("offline-archive.json");
  writeFileSync(file, JSON.stringify(archive));

  await page.goto(`${server.origin}/settings`);
  await page.locator('input[type="file"]').setInputFiles(file);
  await expect(page.getByText(/Library restored|Import completed/).first()).toBeVisible();

  // Visit what must work offline, then wait until the worker controls the page and cached it.
  for (const path of ["/vocabulary", "/transcript"]) await page.goto(`${server.origin}${path}`);
  await expect.poll(() => page.evaluate(async () => {
    const reg = await navigator.serviceWorker.getRegistration();
    const keys = (await caches.keys()).filter((k) => k.startsWith("deutschflow-"));
    const cache = keys.length ? await caches.open(keys[0]) : null;
    const hit = cache ? await cache.match("/transcript") : null;
    return Boolean(reg?.active) && Boolean(hit);
  }), { timeout: 20_000 }).toBe(true);
  // The page itself must be controlled, or a reload goes to the network first on some engines.
  await page.reload();
  await expect.poll(() => page.evaluate(() => navigator.serviceWorker.controller !== null), { timeout: 20_000 }).toBe(true);

  await server.stop();

  await page.goto(`${server.origin}/transcript`);
  await expect(page.locator("h1")).toHaveText("Transcript");
  await page.goto(`${server.origin}/vocabulary`);
  await expect(page.getByText("Offlinewort", { exact: true })).toBeVisible();
  // Data written while offline persists through a reload too.
  await page.reload();
  await expect(page.getByText("Offlinewort", { exact: true })).toBeVisible();
  await context.close();
});
