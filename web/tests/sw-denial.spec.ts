import { expect, test, type Page } from "@playwright/test";
import { TestServer, ensureControlled } from "./helpers/next-server";
import { FaultProxy } from "./helpers/fault-proxy";
import { createTestStorageState } from "./global-setup";

/**
 * Service-worker failure injection for the session purge (IR-002). The browser talks to a
 * fault proxy in front of a real production server, so the worker's OWN requests (the
 * probe it makes after an opaque redirect) can be failed, delayed or answered differently
 * from the navigation, on Chromium, Firefox and WebKit alike.
 *
 * Policy under test: once the online gate refuses a protected navigation (redirect to
 * /login), stale private shell routes must not stay usable as an offline fallback; a
 * redirect that is NOT a refusal (the start_url "/" -> /transcript) must not purge;
 * a purge for a refusal that a later valid response has outdated must not erase the new
 * session's cache; learner data in IndexedDB is never touched.
 */
const PROTECTED = ["/transcript", "/history", "/vocabulary", "/study", "/practice", "/settings"];
let server: TestServer;
let proxy: FaultProxy;
test.beforeAll(async () => {
  const idx = Number(process.env.TEST_PARALLEL_INDEX ?? 0);
  server = new TestServer(process.cwd(), 3350 + idx);
  await server.start();
  proxy = new FaultProxy(3360 + idx, 3350 + idx);
  await proxy.start();
});
test.afterAll(async () => { await proxy.stop(); await server.stop(); });
// The worker's own requests are what is being steered; a page-level mock would bypass them.
test.use({ serviceWorkers: "allow" });

const cachedProtected = (page: Page) => page.evaluate(async (routes) => {
  const out: string[] = [];
  for (const k of (await caches.keys()).filter((n) => n.startsWith("deutschflow-")))
    for (const r of await (await caches.open(k)).keys()) { const p = new URL(r.url).pathname; if (routes.includes(p)) out.push(p); }
  return [...new Set(out)].sort();
}, PROTECTED);

async function warm(browser: import("@playwright/test").Browser, info: import("@playwright/test").TestInfo) {
  proxy.reset();
  const context = await browser.newContext({ storageState: await createTestStorageState() });
  const page = await context.newPage();
  await page.goto(`${proxy.origin}/transcript`);
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).toContain("/transcript");
  await page.reload();
  await ensureControlled(page, info);
  for (const p of ["/history", "/vocabulary", "/study"]) await page.goto(`${proxy.origin}${p}`);
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).toEqual(expect.arrayContaining(["/history", "/vocabulary", "/study", "/transcript"]));
  await page.evaluate(() => new Promise<void>((resolve, reject) => {          // learner data that must survive any purge
    const open = indexedDB.open("df-denial-marker", 1);
    open.onupgradeneeded = () => open.result.createObjectStore("s");
    open.onsuccess = () => { const tx = open.result.transaction("s", "readwrite"); tx.objectStore("s").put("kept", "k"); tx.oncomplete = () => { open.result.close(); resolve(); }; };
    open.onerror = () => reject(open.error);
  }));
  proxy.log.length = 0;                                // warm-up traffic must not satisfy a later "was requested" wait
  return { context, page };
}
const dataKept = (page: Page) => page.evaluate(() => new Promise<string | null>((resolve) => {
  const open = indexedDB.open("df-denial-marker", 1);
  open.onsuccess = () => { const g = open.result.transaction("s").objectStore("s").get("k"); g.onsuccess = () => { open.result.close(); resolve(g.result ?? null); }; };
  open.onerror = () => resolve(null);
}));

test("a refusal whose confirming probe fails is treated conservatively: protected shell purged, then offline serves nothing", async ({ browser }, info) => {
  const { context, page } = await warm(browser, info);
  // Navigation refused; the worker's probe of the same URL fails. "dropAll": browsers retry a reset
  // idempotent request (Firefox: nine times), and a retry that succeeded would be a different
  // scenario - a probe that worked.
  proxy.script("/vocabulary", "login", "dropAll");
  await page.goto(`${proxy.origin}/vocabulary`).catch(() => {});
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).toEqual([]);
  proxy.offline = true;                                // immediately offline: nothing private is available
  await page.goto(`${proxy.origin}/history`).catch(() => {});
  await expect(page.getByRole("heading", { level: 1 })).toHaveCount(0);
  proxy.offline = false;
  expect(await dataKept(page)).toBe("kept");           // IndexedDB untouched
  await context.close();
});

// Asserts the END STATE only: after the network vanishes while the confirming probe is outstanding, the
// protected shell is purged (eventually, within the poll timeout) and learner data is kept. It does NOT
// assert that a second protected navigation attempted inside the purge window is refused; that window
// (probe delay) is a documented residual limit for private use, see docs/audits/FINAL_MERGE_GATE.md.
test("a probe interrupted by loss of the network still ends with the protected shell purged and learner data kept", async ({ browser }, info) => {
  const { context, page } = await warm(browser, info);
  proxy.script("/study", "login", { delayMs: 800, then: "drop" }, "dropAll");
  const nav = page.goto(`${proxy.origin}/study`).catch(() => {});
  await expect.poll(() => proxy.hits("/study")).toBeGreaterThanOrEqual(1);
  proxy.offline = true;                                // the network disappears while the probe is outstanding
  await nav;
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).toEqual([]);
  expect(await dataKept(page)).toBe("kept");
  await context.close();
});

test("a stale refusal (probe slow) does not erase the cache of a session that was valid again in the meantime", async ({ browser }, info) => {
  const { context, page } = await warm(browser, info);
  const second = await context.newPage();              // second tab, same session
  proxy.script("/practice", "login", { delayMs: 2_000, then: "login" });   // probe answers "login" - but late
  const denied = page.goto(`${proxy.origin}/practice`).catch(() => {});
  await expect.poll(() => proxy.hits("/practice")).toBeGreaterThanOrEqual(1);
  await second.goto(`${proxy.origin}/settings`);       // a valid protected response arrives while the probe is out
  await expect.poll(() => cachedProtected(second), { timeout: 20_000 }).toContain("/settings");
  await denied;
  await expect.poll(() => proxy.hits("/practice"), { timeout: 10_000 }).toBeGreaterThanOrEqual(2);   // the probe has completed
  await second.waitForTimeout(3_000);                  // the probe is held 2 s: wait it out and past a (wrongly) stale purge; absence is the assertion
  expect(await cachedProtected(second)).toEqual(expect.arrayContaining(["/settings", "/vocabulary", "/history"]));
  proxy.offline = true;
  await second.goto(`${proxy.origin}/history`);
  await expect(second.getByRole("heading", { level: 1 })).toBeVisible();   // still served offline from cache
  await context.close();
});

test("negative control: start_url redirect and an ordinary non-login redirect do not purge", async ({ browser }, info) => {
  const { context, page } = await warm(browser, info);
  await page.goto(`${proxy.origin}/`);                 // real server: 307 -> /transcript
  await expect(page).toHaveURL(/\/transcript/);
  proxy.script("/history", "redirect:/transcript");    // a redirect that is not a refusal
  await page.goto(`${proxy.origin}/history`).catch(() => {});
  await expect.poll(() => proxy.hits("/history")).toBeGreaterThanOrEqual(2);   // navigation + probe
  await page.waitForTimeout(500);
  expect(await cachedProtected(page)).toEqual(expect.arrayContaining(["/history", "/vocabulary", "/study", "/transcript"]));
  await context.close();
});

test("a slow valid response that lands after a refusal is not written back into the purged cache", async ({ browser }, info) => {
  const { context, page } = await warm(browser, info);
  const second = await context.newPage();
  proxy.script("/practice", { delayMs: 1_500, then: "pass" });         // valid, but slow
  const slow = second.goto(`${proxy.origin}/practice`).catch(() => {});
  await expect.poll(() => proxy.hits("/practice")).toBeGreaterThanOrEqual(1);
  proxy.script("/vocabulary", "login", "login");                       // meanwhile the gate refuses another route
  await page.goto(`${proxy.origin}/vocabulary`).catch(() => {});
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).not.toContain("/vocabulary");
  await slow;
  await page.waitForTimeout(1_000);
  expect(await cachedProtected(page)).toEqual([]);                     // the late 200 did not resurrect protected content
  expect(await dataKept(page)).toBe("kept");
  await context.close();
});

test("a valid session after a purge is cached again", async ({ browser }, info) => {
  const { context, page } = await warm(browser, info);
  proxy.script("/vocabulary", "login", "login");
  await page.goto(`${proxy.origin}/vocabulary`).catch(() => {});
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).toEqual([]);
  await page.goto(`${proxy.origin}/transcript`);                       // gate accepts the cookie again
  await expect.poll(() => cachedProtected(page), { timeout: 20_000 }).toContain("/transcript");
  await context.close();
});
