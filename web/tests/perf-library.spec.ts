import { expect, test } from "@playwright/test";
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
      page.getByRole("button", { name: "Export unencrypted backup", exact: true }).click(),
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
