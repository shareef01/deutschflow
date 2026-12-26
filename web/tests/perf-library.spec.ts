import { expect, test } from "@playwright/test";
import { clickWhenLive } from "./helpers/early-clicks";
import { mkdirSync, statSync, writeFileSync } from "node:fs";
import { dirname } from "node:path";

/**
 * Opt-in (DEUTSCHFLOW_PERF=1) measurement of import, search and export in a real
 * Chromium at 1,000 and 10,000 cards with 3 review events each (Round 3, Priority F).
 * Numbers describe THIS machine's headless Chromium, not a phone: use them to spot
 * regressions and order-of-magnitude problems, not as a device budget.
 * Results are printed and written to DEUTSCHFLOW_PERF_OUT when set.
 */
test.skip(process.env.DEUTSCHFLOW_PERF !== "1", "set DEUTSCHFLOW_PERF=1 to run the performance measurement");
test.setTimeout(300_000);

const uuid = (prefix: number, n: number) => `${prefix}0000000-0000-4000-8000-${n.toString(16).padStart(12, "0")}`;

function archive(cards: number) {
  const vocabulary = [];
  const reviewEvents = [];
  for (let i = 1; i <= cards; i++) {
    vocabulary.push({
      id: i, germanText: `Wort${i}`, germanTextKey: `wort${i}`, englishTranslation: `word number ${i}`,
      timestamp: 1_700_000_000_000 + i, exampleSentence: `Das ist Beispielsatz Nummer ${i} für die Suche.`,
      article: i % 3 === 0 ? "der" : i % 3 === 1 ? "die" : "das", plural: `Wörter${i}`, conjugation: "", synonyms: "", antonyms: "",
      nextReview: 1_700_000_000_000 + i * 1000, interval: 1 + (i % 30), easeFactor: 2.5, reviewCount: 3,
      remoteId: uuid(1, i), lastModifiedAt: 1_700_000_100_000,
    });
    for (let r = 0; r < 3; r++) {
      reviewEvents.push({
        id: i * 3 + r, vocabularyId: i, rating: "GOOD", scheduledDays: r + 1, actualDays: r + 1,
        reviewedAtTimestamp: 1_700_000_200_000 + r * 86_400_000 + i, isExtraPractice: false, remoteId: uuid(2, i * 3 + r),
      });
    }
  }
  return {
    format: "deutschflow-library", version: 4, exportedAt: "2026-12-01T00:00:00.000Z",
    vocabulary, transcripts: [], userStats: [], activityLog: [], reviewEvents, roleplayMessages: [],
  };
}

for (const cards of [1_000, 10_000]) {
  test(`import, search and export at ${cards} cards`, async ({ page }, testInfo) => {
    const file = testInfo.outputPath(`library-${cards}.json`);
    mkdirSync(dirname(file), { recursive: true });
    writeFileSync(file, JSON.stringify(archive(cards)));
    const bytes = statSync(file).size;

    await page.goto("/settings");
    const t0 = Date.now();
    await page.locator('input[type="file"]').setInputFiles(file);
    await expect(page.getByText(/Library restored|Import completed/).first()).toBeVisible({ timeout: 240_000 });
    const importMs = Date.now() - t0;

    await page.goto("/vocabulary");
    const search = page.getByPlaceholder(/search/i).first();
    await expect(search).toBeVisible();
    const searchTimes: number[] = [];
    for (const q of [`Wort${cards}`, "Beispielsatz Nummer 5", "wörter99", "zzzz-nothing"]) {
      await search.fill("");
      const s = Date.now();
      await search.fill(q);
      await page.waitForFunction(() => document.querySelector("[aria-live=polite]")?.textContent?.match(/\d/) != null);
      await page.waitForTimeout(50);
      searchTimes.push(Date.now() - s);
    }

    await page.goto("/settings");
    const e0 = Date.now();
    const [download] = await Promise.all([
      page.waitForEvent("download", { timeout: 240_000 }),
      clickWhenLive(page.getByRole("button", { name: "Export unencrypted backup", exact: true })),
    ]);
    const out = testInfo.outputPath("export.json");
    await download.saveAs(out);
    const exportMs = Date.now() - e0;
    const heapMb = await page.evaluate(() => ((performance as unknown as { memory?: { usedJSHeapSize: number } }).memory?.usedJSHeapSize ?? 0) / 1048576);

    const result = { cards, reviewEvents: cards * 3, archiveBytes: bytes, exportBytes: statSync(out).size, importMs, searchMs: searchTimes, exportMs, jsHeapMb: Math.round(heapMb) };
    console.log("PERF " + JSON.stringify(result));
    if (process.env.DEUTSCHFLOW_PERF_OUT) writeFileSync(process.env.DEUTSCHFLOW_PERF_OUT, JSON.stringify(result) + "\n", { flag: "a" });
  });
}

/**
 * Where does the first search's time go? (Round 4.) Each timing is measured in the
 * page: from the input event to two animation frames after the result count changes,
 * so Playwright's own round trips are excluded. Conditions are named:
 *   cold  = first search after the list finished loading, nothing typed before
 *   warm  = a later, different query
 * Heap: peak is the maximum JSHeapUsedSize sampled every 100 ms during import;
 * retained is JSHeapUsedSize after a forced GC once the page is idle. Long tasks are
 * the main-thread blocks over 50 ms seen while searching.
 */
test("search timing decomposition at 10000 cards", async ({ page, context }, testInfo) => {
  const file = testInfo.outputPath("library-10000.json");
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, JSON.stringify(archive(10_000)));
  const cdp = await context.newCDPSession(page);
  await cdp.send("Performance.enable");
  const heap = async () => ((await cdp.send("Performance.getMetrics")).metrics.find((m) => m.name === "JSHeapUsedSize")?.value ?? 0) / 1048576;

  await page.goto("/settings");
  let peak = 0;
  const sampler = setInterval(() => { void heap().then((h) => { if (h > peak) peak = h; }); }, 100);
  const t0 = Date.now();
  await page.locator('input[type="file"]').setInputFiles(file);
  await expect(page.getByText(/Library restored|Import completed/).first()).toBeVisible({ timeout: 240_000 });
  const importMs = Date.now() - t0;
  clearInterval(sampler);

  const loadStart = Date.now();
  await page.goto("/vocabulary");
  await expect(page.getByText(/10,?000/).first()).toBeVisible({ timeout: 60_000 }); // list loaded: its stats line shows the count
  const loadMs = Date.now() - loadStart;
  await page.waitForTimeout(Number(process.env.DEUTSCHFLOW_PERF_SETTLE_MS ?? 500)); // let idle work settle; measurement hygiene, not synchronisation

  await page.evaluate(() => {
    const w = window as unknown as { __long: number[] };
    w.__long = [];
    new PerformanceObserver((l) => l.getEntries().forEach((e) => w.__long.push(Math.round(e.duration)))).observe({ type: "longtask", buffered: false });
  });
  const search = page.getByPlaceholder(/search/i).first();
  const measure = async (q: string) => {
    await search.fill("");
    await page.waitForTimeout(200);
    const t = await Promise.all([
      page.evaluate(() => new Promise<number>((resolve) => {
        const el = document.querySelector("[aria-live=polite]")!;
        const before = el.textContent;
        const start = performance.now();
        const done = () => requestAnimationFrame(() => requestAnimationFrame(() => resolve(performance.now() - start)));
        const obs = new MutationObserver(() => { if (el.textContent !== before) { obs.disconnect(); done(); } });
        obs.observe(el, { childList: true, subtree: true, characterData: true });
        (window as unknown as { __go: () => void }).__go = () => {};
      })),
      search.fill(q),
    ]);
    return Math.round(t[0]);
  };
  const cold = await measure("Wort9999");
  const warm: number[] = [];
  for (const q of ["Beispielsatz Nummer 5", "wörter99", "word number 7"]) warm.push(await measure(q));
  const longTasks = await page.evaluate(() => (window as unknown as { __long: number[] }).__long);

  await cdp.send("HeapProfiler.enable");
  await cdp.send("HeapProfiler.collectGarbage");
  const retained = await heap();
  const result = { cards: 10_000, importMs, loadMs, firstSearchMs: cold, laterSearchMs: warm, longTasksMs: longTasks, peakHeapMb: Math.round(peak), retainedHeapMb: Math.round(retained) };
  console.log("PERF2 " + JSON.stringify(result));
  if (process.env.DEUTSCHFLOW_PERF_OUT) writeFileSync(process.env.DEUTSCHFLOW_PERF_OUT, JSON.stringify(result) + "\n", { flag: "a" });
});
