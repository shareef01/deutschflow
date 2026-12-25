import { test, expect, type Page, type Route } from "@playwright/test";
import { typeSentence } from "./helpers/typed-sentence";

/**
 * Round 4 (P1): ordering and lifetime of translation requests against the production
 * build, with Groq mocked and gated by the test. No live inference.
 * Gates are explicit promises, never sleeps.
 */
test.use({ serviceWorkers: "block" });

const CORS = {
  "access-control-allow-origin": "*",
  "access-control-allow-headers": "authorization, content-type",
  "access-control-allow-methods": "POST, OPTIONS",
};
const body = (translation: string) => JSON.stringify({
  choices: [{ message: { content: JSON.stringify({ translation, keywords: [], example: "", grammar: [] }) }, finish_reason: "stop" }],
});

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

/** Answers each Groq call from a queue the test controls, so it decides the order. */
function gatedGroq(page: Page) {
  const pending: { text: string; release: (t: string) => void }[] = [];
  let calls = 0;
  void page.route("https://api.groq.com/**", async (route: Route) => {
    if (route.request().method() === "OPTIONS") return route.fulfill({ status: 204, headers: CORS });
    calls++;
    const sent = route.request().postData() ?? "";
    const answer = await new Promise<string>((resolve) => pending.push({ text: sent, release: resolve }));
    await route.fulfill({ status: 200, contentType: "application/json", headers: CORS, body: body(answer) }).catch(() => {});
  });
  return { pending, calls: () => calls };
}

test.describe("typed input", () => {
  test.beforeEach(async ({ page }) => {
    await page.addInitScript(() => {
      delete (window as unknown as Record<string, unknown>).SpeechRecognition;
      delete (window as unknown as Record<string, unknown>).webkitSpeechRecognition;
    });
  });

  test("typeSentence survives a page whose scripts start late", async ({ page }) => {
    const g = gatedGroq(page);
    await configure(page);
    let release!: () => void;
    const held = new Promise<void>((resolve) => (release = resolve));
    await page.route("**/_next/static/**/*.js", async (route) => { await held; await route.continue(); });
    await page.goto("/transcript", { waitUntil: "domcontentloaded" });

    const typing = typeSentence(page, "Guten Morgen");
    const input = page.getByLabel("Type a German sentence", { exact: true });
    // Typed into the server's HTML: the field shows it, but the app does not have it.
    await expect(input).toHaveValue("Guten Morgen");
    await expect(page.getByRole("button", { name: "Translate", exact: true })).toBeDisabled();
    release();
    await typing;

    await input.press("Enter");
    await expect.poll(() => g.pending.length).toBe(1);
    expect(g.pending[0].text).toContain("Guten Morgen");
    g.pending[0].release("Good morning");
    await expect(page.getByText("Good morning", { exact: true })).toBeVisible();
  });

  test("a second submit while a request is in flight is impossible and sends one request", async ({ page }) => {
    const g = gatedGroq(page);
    await configure(page);
    await page.goto("/transcript");
    const input = await typeSentence(page, "Guten Morgen");
    await input.press("Enter");
    await expect(input).toBeDisabled();
    await expect.poll(() => g.pending.length).toBe(1);
    // The field is locked, so the draft cannot be edited or re-submitted mid-flight.
    await input.press("Enter", { noWaitAfter: true }).catch(() => {});
    await page.getByRole("button", { name: "Translate", exact: true }).click({ force: true, trial: false }).catch(() => {});
    expect(g.calls()).toBe(1);
    g.pending[0].release("Good morning");
    await expect(page.getByText("Good morning", { exact: true })).toBeVisible();
    await expect(input).toHaveValue("");
  });

  test("leaving during a request then returning shows no stale answer and saves the sentence once", async ({ page }) => {
    const g = gatedGroq(page);
    await configure(page);
    await page.goto("/transcript");
    await typeSentence(page, "Guten Abend");
    await page.getByRole("button", { name: "Translate", exact: true }).click();
    await expect.poll(() => g.pending.length).toBe(1);
    await page.getByRole("link", { name: "Library", exact: true }).click();
    await expect(page.getByRole("heading", { name: "Library", exact: true })).toBeVisible();
    g.pending[0].release("Good evening");
    await page.getByRole("link", { name: "Transcript", exact: true }).click();
    await expect(page.getByLabel("Type a German sentence", { exact: true })).toBeEnabled();
    await expect(page.getByText("Good evening", { exact: true })).toHaveCount(0);
    await page.goto("/history");
    await expect(page.getByText("Guten Abend", { exact: true })).toHaveCount(1);
  });
});

test.describe("spoken input", () => {
  test("a late answer to a superseded utterance cannot replace the newer one", async ({ page }) => {
    await page.addInitScript(() => {
      const w = window as unknown as Record<string, unknown>;
      Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: async () => ({ getTracks: () => [{ stop() {} }] }) } });
      const box: { current: { onresult?: (e: unknown) => void; onend?: () => void } | null } = { current: null };
      w.SpeechRecognition = class {
        onresult?: (e: unknown) => void; onend?: () => void; onerror?: () => void; onstart?: () => void;
        continuous = false; interimResults = false; lang = "";
        start() { box.current = this; w.__started = ((w.__started as number | undefined) ?? 0) + 1; queueMicrotask(() => this.onstart?.()); }
        stop() {} abort() {}
      };
      w.__say = (text: string) => {
        const r = box.current!;
        r.onresult?.({ resultIndex: 0, results: Object.assign([Object.assign([{ transcript: text }], { isFinal: true })], { length: 1 }) });
        r.onend?.();
      };
    });
    const g = gatedGroq(page);
    await configure(page);
    await page.goto("/transcript");
    const say = async (t: string, session: number) => {
      await page.waitForFunction((n) => ((window as unknown as { __started?: number }).__started ?? 0) >= n, session);
      await page.evaluate((x) => (window as unknown as { __say: (s: string) => void }).__say(x), t);
    };

    await page.getByRole("button", { name: "Start recording", exact: true }).click();
    await say("erster Satz", 1);
    await expect.poll(() => g.pending.length).toBe(1);
    // Record again while the first answer is outstanding.
    await page.getByRole("button", { name: "Start recording", exact: true }).click();
    await say("zweiter Satz", 2);
    await expect.poll(() => g.pending.length).toBe(2);
    g.pending[1].release("second sentence");
    await expect(page.getByText("second sentence", { exact: true })).toBeVisible();
    // The first, superseded request now answers late.
    g.pending[0].release("first sentence");
    await page.waitForFunction(() => document.body.innerText.includes("second sentence"));
    await expect(page.getByText("first sentence", { exact: true })).toHaveCount(0);
    await expect(page.getByText("second sentence", { exact: true })).toBeVisible();
  });
});
