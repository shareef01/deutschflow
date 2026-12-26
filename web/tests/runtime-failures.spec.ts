import { test, expect, type Page } from "@playwright/test";
import { typeSentence } from "./helpers/typed-sentence";
import { clickWhenLive } from "./helpers/early-clicks";
import { readFileSync } from "node:fs";

/**
 * Round 2: failure paths and persistence against the production build, with Groq
 * mocked at the network layer. Nothing here contacts a real provider.
 */
async function configure(page: Page) {
  await page.goto("/settings");
  // Filling before the page has hydrated is lost on slower engines; retry until Save enables.
  await expect(async () => {
    await page.getByLabel("Groq API key", { exact: true }).fill("audit-test-key");
    await expect(page.getByRole("button", { name: "Save", exact: true })).toBeEnabled({ timeout: 1_000 });
  }).toPass({ timeout: 15_000 });
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await expect(page.getByText("A key is saved on this device.", { exact: true })).toBeVisible();
  await page.getByRole("dialog").getByRole("button", { name: "OK", exact: true }).click();
}


/**
 * Fulfils a mocked Groq call with the CORS headers a real cross-origin response
 * carries. Chromium and Firefox accept an un-headed fulfil; WebKit enforces CORS on
 * it, so without these headers every mocked answer is rejected there. Preflights
 * are answered and not counted.
 */
type Fulfil = { status?: number; body: string; headers?: Record<string, string> };
const CORS = {
  "access-control-allow-origin": "*",
  "access-control-allow-headers": "authorization, content-type",
  "access-control-allow-methods": "POST, OPTIONS",
};
async function groq(route: import("@playwright/test").Route, make: () => Fulfil | Promise<Fulfil> | "abort", onCall?: () => void) {
  if (route.request().method() === "OPTIONS") return route.fulfill({ status: 204, headers: CORS });
  onCall?.();
  const r = await make();
  if (r === "abort") return route.abort("failed");
  return route.fulfill({ status: r.status ?? 200, contentType: "application/json", body: r.body, headers: { ...CORS, ...(r.headers ?? {}) } });
}

const okBody = JSON.stringify({
  choices: [{ message: { content: JSON.stringify({ translation: "Good morning", keywords: ["Morgen"], example: "Guten Morgen", grammar: [] }) }, finish_reason: "stop" }],
});

async function translate(page: Page) {
  await page.goto("/transcript");
  await typeSentence(page, "Guten Morgen");
  await page.getByRole("button", { name: "Translate", exact: true }).click();
}

// Playwright's page.route does not see cross-origin fetches that a registered service
// worker is controlling on WebKit: the mocked Groq calls went to the real API. These
// tests are about AI and persistence failures, not the worker (covered by the
// sw-update and logout specs), so the worker is blocked here. Without this, WebKit
// sent a fake key to api.groq.com and got a genuine 401.
test.use({ serviceWorkers: "block" });

// Typed input is only offered when speech recognition is unavailable.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    delete (window as unknown as Record<string, unknown>).SpeechRecognition;
    delete (window as unknown as Record<string, unknown>).webkitSpeechRecognition;
  });
});

test("a rejected credential is reported, not retried, and the input survives", async ({ page }) => {
  let calls = 0;
  await page.route("https://api.groq.com/**", (route) =>
    groq(route, () => ({ status: 401, body: JSON.stringify({ error: { message: "Invalid API Key" } }) }), () => { calls++; }));
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await configure(page);
  await translate(page);
  await expect(page.getByText(/rejected|invalid/i).first()).toBeVisible();
  expect(calls).toBe(1);
  await expect(page.getByLabel("Type a German sentence", { exact: true })).toBeVisible();
  expect(errors).toEqual([]);
});

test("NF-004: a failed translation keeps the typed sentence; retry needs no retyping; success clears it", async ({ page }) => {
  let fail = true;
  await page.route("https://api.groq.com/**", (route) =>
    groq(route, () => (fail ? "abort" : { body: okBody })));
  await configure(page);
  await translate(page);
  await expect(page.getByText(/failed|network|try again|couldn/i).first()).toBeVisible({ timeout: 15_000 });
  const input = page.getByLabel("Type a German sentence", { exact: true });
  await expect(input).toHaveValue("Guten Morgen");
  await expect(page.getByRole("button", { name: "Translate", exact: true })).toBeEnabled();
  fail = false;
  await page.getByRole("button", { name: "Translate", exact: true }).click();
  await expect(page.getByText("Good morning", { exact: true })).toBeVisible();
  await expect(input).toHaveValue("");
});

for (const [name, status, body] of [
  ["rate limit (429)", 429, '{"error":{"message":"slow down"}}'],
  ["rejected key (401)", 401, '{"error":{"message":"bad key"}}'],
  ["malformed model output", 200, JSON.stringify({ choices: [{ message: { content: "not json at all" }, finish_reason: "stop" }] })],
  ["truncated model output", 200, JSON.stringify({ choices: [{ message: { content: '{"translation":"Gut' }, finish_reason: "length" }] })],
] as const) {
  test(`NF-004: the typed sentence survives ${name}`, async ({ page }) => {
    await page.route("https://api.groq.com/**", (route) =>
      groq(route, () => ({ status, body, headers: (status === 429 ? { "Retry-After": "1" } : {}) as Record<string, string> })));
    await configure(page);
    await translate(page);
    await expect(page.getByLabel("Type a German sentence", { exact: true })).toHaveValue("Guten Morgen", { timeout: 20_000 });
    await expect(page.getByRole("button", { name: "Translate", exact: true })).toBeEnabled();
  });
}

test("NF-004: a slow answer keeps the field locked, and a cancelled request does not clear the draft", async ({ page }) => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  await page.route("https://api.groq.com/**", (route) =>
    groq(route, async () => { await gate; return { body: okBody }; }));
  await configure(page);
  await translate(page);
  const input = page.getByLabel("Type a German sentence", { exact: true });
  await expect(input).toBeDisabled();
  await expect(input).toHaveValue("Guten Morgen");
  release();
  await expect(page.getByText("Good morning", { exact: true })).toBeVisible();
  await expect(input).toHaveValue("");
});

test("the app still boots and navigates when every cache write fails", async ({ page }) => {
  await page.addInitScript(() => {
    const reject = () => Promise.reject(new DOMException("quota", "QuotaExceededError"));
    if (window.caches) {
      Object.defineProperty(window.caches, "open", { value: reject, configurable: true });
    }
  });
  const errors: string[] = [];
  // WebKit reports a same-origin fetch that a navigation cancels (the router's
  // `?_rsc=` prefetches, the worker registration request) as an unhandled "due to
  // access control checks" rejection. That is the navigation abort, not a cache-write
  // failure, and it varies with timing (observed in 1-2 of 3 WebKit runs). Anything
  // else, including every error that names caches or quota, still fails the test.
  const navigationAbort = /(?:_rsc=|\/sw\.js\?v=).*due to access control checks/;
  page.on("pageerror", (e) => { if (!navigationAbort.test(e.message)) errors.push(e.message); });
  await page.goto("/transcript");
  await expect(page.locator("h1")).toBeVisible();
  await page.goto("/vocabulary");
  await expect(page.locator("h1")).toBeVisible();
  expect(errors).toEqual([]);
});

test("export then repeated restore keeps exactly one card and reports success", async ({ page }, testInfo) => {
  await page.route("https://api.groq.com/**", (route) => groq(route, () => ({ body: okBody })));
  await configure(page);
  await translate(page);
  await expect(page.getByText("Good morning", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Save to library", exact: true }).click();
  await expect(page.getByText("Saved to your library.", { exact: true })).toBeVisible();

  await page.goto("/settings");
  const [download] = await Promise.all([
    page.waitForEvent("download"),
    clickWhenLive(page.getByRole("button", { name: "Export unencrypted backup", exact: true })),
  ]);
  const path = testInfo.outputPath("backup.json");
  await download.saveAs(path);
  const archive = JSON.parse(readFileSync(path, "utf8"));
  expect(archive.format).toBe("deutschflow-library");
  expect(archive.vocabulary.length).toBeGreaterThan(0);

  for (let i = 0; i < 2; i++) {
    await page.locator('input[type="file"]').setInputFiles(path);
    await expect(page.getByText(/Library restored|Import completed/).first()).toBeVisible();
  }
  await page.goto("/vocabulary");
  await expect(page.getByText("Good morning", { exact: true })).toHaveCount(1);
});
