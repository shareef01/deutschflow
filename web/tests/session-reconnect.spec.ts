import { expect, test } from "@playwright/test";
import { writeFileSync } from "node:fs";
import { createSessionToken, deriveSessionSigningSecret, SESSION_COOKIE } from "../src/lib/auth/session";
import { createTestStorageState } from "./global-setup";
import { TestServer } from "./helpers/next-server";
import { TEST_PASSWORD, TEST_SESSION_SECRET } from "./global-setup";

/**
 * Long offline period, then reconnect with a session that is no longer valid
 * (Round 4). Tokens are minted by the app's own signer, with explicit timestamps and
 * epochs, so nothing depends on waiting or on a mocked clock.
 *
 * Intended policy, as implemented: offline, the learner keeps using what is on the
 * device (local ownership is never revoked by a server that cannot be reached). The
 * first online navigation with an invalid session is sent to /login and the protected
 * shell cache is purged; learner data in IndexedDB is NOT erased. Signing in again
 * restores access to the same data.
 */
let server: TestServer;
test.describe.configure({ mode: "serial" });
test.beforeAll(async () => {
  server = new TestServer(process.cwd(), 3330 + Number(process.env.TEST_PARALLEL_INDEX ?? 0));
  await server.start();
});
test.afterAll(() => server.stop());

const archive = {
  format: "deutschflow-library", version: 4, exportedAt: "2026-12-01T00:00:00.000Z",
  vocabulary: [{
    id: 1, germanText: "Sitzungswort", germanTextKey: "sitzungswort", englishTranslation: "session word", timestamp: 1_700_000_000_000,
    exampleSentence: "", article: "das", plural: "", conjugation: "", synonyms: "", antonyms: "", nextReview: 0, interval: 0,
    easeFactor: 2.5, reviewCount: 0, remoteId: "00000000-0000-4000-8000-0000000000cc", lastModifiedAt: 1_700_000_100_000,
  }],
  transcripts: [], userStats: [], activityLog: [], reviewEvents: [], roleplayMessages: [],
};

const cookie = (value: string) => ({ name: SESSION_COOKIE, value, domain: "localhost", path: "/", httpOnly: true, secure: false, sameSite: "Lax" as const });

for (const kind of ["expired", "revoked-by-epoch"] as const) {
  test(`${kind}: offline use continues, reconnect goes to login, data survives, signing in restores it`, async ({ browser }, testInfo) => {
    const context = await browser.newContext({ storageState: await createTestStorageState() });
    const page = await context.newPage();
    const file = testInfo.outputPath("archive.json");
    writeFileSync(file, JSON.stringify(archive));

    await page.goto(`${server.origin}/settings`);
    await page.locator('input[type="file"]').setInputFiles(file);
    await expect(page.getByText(/Library restored|Import completed/).first()).toBeVisible();
    await page.goto(`${server.origin}/vocabulary`);
    await expect(page.getByText("Sitzungswort", { exact: true })).toBeVisible();
    await expect.poll(() => page.evaluate(async () => {
      const keys = (await caches.keys()).filter((k) => k.startsWith("deutschflow-"));
      return keys.length > 0 && Boolean(await (await caches.open(keys[0])).match("/vocabulary"));
    }), { timeout: 20_000 }).toBe(true);
    await page.reload();
    await expect.poll(() => page.evaluate(() => navigator.serviceWorker.controller !== null), { timeout: 20_000 }).toBe(true);

    // Network gone for a long time: the session ages out meanwhile (replace the cookie with an invalid one).
    await server.stop();
    const goodKey = await deriveSessionSigningSecret(TEST_SESSION_SECRET, TEST_PASSWORD, "1");
    const badToken = kind === "expired"
      ? await createSessionToken(goodKey, Date.now() - 2 * 3600 * 1000, 3600)
      : await createSessionToken(await deriveSessionSigningSecret(TEST_SESSION_SECRET, TEST_PASSWORD, "2"));
    await context.addCookies([cookie(badToken)]);

    // Offline: the device still works for its owner.
    await page.goto(`${server.origin}/vocabulary`);
    await expect(page.getByText("Sitzungswort", { exact: true })).toBeVisible();

    // Reconnect.
    await server.start();
    await page.goto(`${server.origin}/vocabulary`);
    await expect(page).toHaveURL(/\/login/);

    // The documented purge happened: no protected route remains cached.
    expect(await page.evaluate(async () => {
      const out: string[] = [];
      for (const k of (await caches.keys()).filter((n) => n.startsWith("deutschflow-"))) for (const r of await (await caches.open(k)).keys()) out.push(new URL(r.url).pathname);
      return out.filter((p) => ["/vocabulary", "/transcript", "/study", "/history", "/practice", "/settings"].includes(p));
    })).toEqual([]);
    // Learner data is still on the device; the protected shell is no longer served from cache.
    expect(await page.evaluate(async () => (await indexedDB.databases()).length)).toBeGreaterThan(0);
    await server.stop();
    await page.goto(`${server.origin}/vocabulary`);
    await expect(page.getByText("Sitzungswort", { exact: true })).toHaveCount(0);

    // Signing in again restores access to the same data.
    await server.start();
    await context.addCookies([cookie(await createSessionToken(goodKey))]);
    await page.goto(`${server.origin}/vocabulary`);
    await expect(page.getByText("Sitzungswort", { exact: true })).toBeVisible();
    await context.close();
  });
}
