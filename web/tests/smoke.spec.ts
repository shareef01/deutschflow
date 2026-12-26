import { expect, test, type Page } from "@playwright/test";
import { TEST_PASSWORD } from "./global-setup";
import { clickWhenLive, openAddWord, switchToGerman } from "./helpers/early-clicks";

/**
 * Smoke suite: the five tab routes load, the bottom bar becomes a rail at the
 * 768px breakpoint, the app boots offline after one visit, and the language
 * switch flips the UI to German.
 */

const ROUTES = ["/transcript", "/history", "/vocabulary", "/study", "/practice"] as const;

/**
 * The ground, per scheme. globals.css defines --color-background once in @theme
 * and again under `@media (prefers-color-scheme: light)`; these are the two
 * values, in the form getComputedStyle returns.
 *
 * These tests used to hardcode the dark one, which passed only because
 * Playwright's default scheme happened to render it - it does not; the default
 * is light, and the app was dark whatever the browser asked for. That is exactly
 * the bug the light theme fixes, so the assertion now follows the scheme.
 */
const GROUND = {
  light: "rgb(245, 247, 250)",
  dark: "rgb(10, 14, 22)",
} as const;

for (const route of ROUTES) {
  test(`route ${route} loads`, async ({ page }) => {
    const response = await page.goto(route);
    expect(response?.status()).toBe(200);
    // The URL, first. These assertions used to be satisfied by the login page -
    // it has an h1 and the same background - so all five passed while the app
    // was never reached. Anything that can be true on /login proves nothing.
    expect(new URL(page.url()).pathname).toBe(route);
    await expect(page.getByRole("navigation", { name: "Primary" })).toBeVisible();
    await expect(page.locator("h1")).toBeVisible();
    // The app shell (the glass surface language) renders behind every screen.
    await expect(page.locator("body")).toHaveCSS("background-color", GROUND.light);
  });
}

test.describe("the access gate", () => {
  // No session: the point of these two.
  test.use({ storageState: { cookies: [], origins: [] } });

  test("sends an unauthenticated visitor to the login page", async ({ page }) => {
    await page.goto("/transcript");

    expect(new URL(page.url()).pathname).toBe("/login");
    // The destination is preserved for the redirect back.
    expect(new URL(page.url()).searchParams.get("from")).toBe("/transcript");
    await expect(page.getByRole("navigation", { name: "Primary" })).toHaveCount(0);
  });

  test("refuses a forged cookie", async ({ page, context }) => {
    // The old gate admitted this exact value; the signature is what stops it now.
    await context.addCookies([
      { name: "df_access", value: "granted", domain: "localhost", path: "/" },
    ]);

    await page.goto("/transcript");

    expect(new URL(page.url()).pathname).toBe("/login");
  });

  test("accepts the configured password through the HTTP login endpoint", async ({ page }) => {
    await page.goto("/login?from=/history");
    await page.getByLabel("Master Key").fill(TEST_PASSWORD);
    await page.getByRole("button", { name: "Unlock" }).click();

    await expect(page).toHaveURL(/\/history$/);
    await expect(page.locator("h1")).toHaveText("History");
  });

  test("returns HTTP 429 with Retry-After instead of sleeping a throttled request", async ({ request }) => {
    for (let attempt = 0; attempt < 3; attempt++) {
      const response = await request.post("/api/login", {
        form: { password: "definitely-wrong", from: "/history" },
      });
      expect(response.status()).toBe(401);
    }

    const throttled = await request.post("/api/login", {
      form: { password: "definitely-wrong", from: "/history" },
    });
    expect(throttled.status()).toBe(429);
    expect(Number(throttled.headers()["retry-after"])).toBeGreaterThan(0);
  });
});

test.describe("a click before the page's scripts have run", () => {
  /** Loads a route with its scripts held back; the returned function lets them go. */
  async function gotoWithoutScripts(page: Page, route: string) {
    let release!: () => void;
    const held = new Promise<void>((resolve) => (release = resolve));
    await page.route("**/_next/static/**/*.js", async (r) => { await held; await r.continue(); });
    await page.goto(route, { waitUntil: "domcontentloaded" });
    return release;
  }

  test("openAddWord recovers from a lost click", async ({ page }) => {
    const release = await gotoWithoutScripts(page, "/vocabulary");
    await page.getByRole("button", { name: "Add a word" }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);

    const opening = openAddWord(page);
    release();
    await opening;
    await expect(page.getByRole("dialog")).toHaveCount(1);
  });

  test("switchToGerman recovers from a lost click", async ({ page }) => {
    const release = await gotoWithoutScripts(page, "/settings");
    const german = page.getByRole("radio", { name: "Deutsch", exact: true });
    await german.click();
    // The browser checks the radio on its own, but the app has not switched.
    await expect(german).toBeChecked();
    await expect(page.locator("h1")).toHaveText("Settings");

    const switching = switchToGerman(page);
    release();
    await switching;
    await expect(german).toBeChecked();
  });

  test("clickWhenLive waits, then clicks exactly once", async ({ page }) => {
    const release = await gotoWithoutScripts(page, "/settings");
    // Its name changes with its state, so match both.
    const reveal = page.getByRole("button", { name: /^(Show|Hide) API key$/ });
    await reveal.click();
    await expect(reveal).toHaveAccessibleName("Show API key");

    const clicking = clickWhenLive(reveal);
    release();
    await clicking;
    // One click shows the key; a second would hide it again.
    await expect(reveal).toHaveAccessibleName("Hide API key");
  });
});

test("bottom bar below 768px, rail at and above 768px", async ({ page }) => {
  await page.setViewportSize({ width: 400, height: 800 });
  await page.goto("/transcript");

  const primaryNav = page.getByRole("navigation", { name: "Primary" });
  await expect(primaryNav).toBeVisible();
  // On a phone the five destinations are the fixed bottom bar.
  await expect(primaryNav).toHaveCSS("position", "fixed");

  await page.setViewportSize({ width: 1024, height: 800 });
  // At desktop width the same destinations sit in the left-hand rail.
  await expect(primaryNav).toBeVisible();
  let boundingBox = (await primaryNav.boundingBox())!;
  expect(boundingBox.x).toBeLessThan(10);

  // On a wide laptop the rail must hug the screen edge — not float inside the
  // centred content band (it used to sit ~200px in on a 1440px screen).
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(primaryNav).toBeVisible();
  boundingBox = (await primaryNav.boundingBox())!;
  expect(boundingBox.x).toBe(0);
});

test("navigation reaches all five tabs", async ({ page }) => {
  await page.setViewportSize({ width: 1024, height: 800 });
  await page.goto("/transcript");

  const rail = page.getByRole("navigation", { name: "Primary" });
  await rail.getByText("History").click();
  await expect(page).toHaveURL(/\/history/);
  await expect(page.getByText("No transcripts found")).toBeVisible();

  await rail.getByText("Library").click();
  await expect(page).toHaveURL(/\/vocabulary/);
  await expect(page.getByText("Your library is empty")).toBeVisible();
});

test("offline boot after one online visit", async ({ page, context }) => {
  await page.goto("/transcript");
  // Wait for the service worker to take control of this page.
  await page.evaluate(async () => {
    await navigator.serviceWorker.ready;
    await navigator.serviceWorker.ready;
  });

  await context.setOffline(true);
  await page.reload();
  // The cached shell answers instead of the network error page.
  await expect(page.getByText(/Tap to start|can.t recognise speech/)).toBeVisible();
  await expect(page.locator("h1")).toBeVisible();
});

test("language switch flips the UI to German", async ({ page }) => {
  await page.goto("/settings");

  await switchToGerman(page);

  // The shell title and the settings section header react immediately.
  await expect(page.locator("h1")).toHaveText("Einstellungen");
  await expect(page.getByText("KI & Übersetzung")).toBeVisible();
  await expect(page.getByText("Lernfortschritt")).toBeVisible();
  await expect(page.getByText("Deutsche Aussprache automatisch abspielen")).toBeVisible();
});

test("saving an API key reports in the current language", async ({ page }) => {
  await page.goto("/settings");

  // German UI first: the save confirmation must be German too, not the
  // hardcoded English the hook used to return.
  await switchToGerman(page);
  await expect(page.locator("h1")).toHaveText("Einstellungen");

  const input = page.getByPlaceholder("Füge hier deinen Groq-Schlüssel ein");
  await input.fill("gsk_fake_key_for_smoke");
  await page.getByRole("button", { name: "Speichern" }).click();

  await expect(page.getByText("API-Schlüssel gespeichert.")).toBeVisible();
  await page.getByRole("button", { name: "OK" }).click();
});

test.describe("the theme follows the system", () => {
  for (const scheme of ["light", "dark"] as const) {
    test(`prefers-color-scheme: ${scheme} paints its own ground`, async ({ page }) => {
      await page.emulateMedia({ colorScheme: scheme });
      await page.goto("/transcript");

      await expect(page.locator("body")).toHaveCSS("background-color", GROUND[scheme]);

      // The ground alone would pass on a page that never got its text colour, so
      // check the ink flipped too - and that it is the readable end of the ramp,
      // not the dark theme's white sitting on the light theme's near-white.
      const ink = await page
        .locator("h1")
        .evaluate((el) => getComputedStyle(el).color);
      expect(ink).toBe(scheme === "light" ? "rgb(10, 14, 22)" : "rgb(255, 255, 255)");
    });
  }

  test("switching scheme at runtime re-themes without a reload", async ({ page }) => {
    await page.emulateMedia({ colorScheme: "dark" });
    await page.goto("/transcript");
    await expect(page.locator("body")).toHaveCSS("background-color", GROUND.dark);

    // No reload: the theme is CSS custom properties under a media query, so the
    // browser repaints on its own. A JS-driven theme would need one.
    await page.emulateMedia({ colorScheme: "light" });
    await expect(page.locator("body")).toHaveCSS("background-color", GROUND.light);
  });
});

test.describe("the library row menu", () => {
  /**
   * The row carries `content-visibility: auto` so a thousand-word library does
   * not paint what is off screen. That applies paint containment whether or not
   * the row is visible, which clipped the row's own overflow menu — Delete fell
   * outside the ~80px row and the menu's full-screen dismiss backdrop was
   * trapped inside it. Nothing caught that, so this does: it drives the menu the
   * way a user does, and Playwright's actionability check fails on an element
   * that is painted but not hittable.
   */
  test("Edit and Delete are reachable on a row that is windowed", async ({ page }) => {
    await page.goto("/vocabulary");

    await openAddWord(page);
    await page.getByLabel("German").fill("das Fahrrad");
    await page.getByLabel("Translation").fill("the bicycle");
    await page.getByRole("button", { name: "Add to library" }).click();

    const row = page.locator("li", { hasText: "das Fahrrad" }).first();
    await expect(row).toBeVisible();

    await row.getByRole("button", { name: "More actions" }).click();

    // Both live in the popover that used to be clipped away.
    await expect(row.getByRole("menuitem", { name: "Edit" }).or(row.getByRole("button", { name: "Edit" }))).toBeVisible();
    await row.getByRole("menuitem", { name: "Delete" }).or(row.getByRole("button", { name: "Delete" })).click();

    // The delete landed, and the undo path is offered rather than a silent loss.
    await expect(page.getByText("Word deleted.")).toBeVisible();
    await page.getByRole("button", { name: "Undo" }).click();
    await expect(page.locator("li", { hasText: "das Fahrrad" }).first()).toBeVisible();
  });
});

test("a dialog gives focus to itself, not to its dismiss backdrop", async ({ page }) => {
  // The focus trap took focusable()[0], and the first focusable descendant of the
  // dialog is the full-screen Dismiss backdrop — so opening a dialog announced
  // "Dismiss, button" to a screen reader and the first Enter cancelled it. This
  // dialog is the one to check: it has no autoFocus field to mask the bug.
  await page.goto("/settings");
  await clickWhenLive(page.getByRole("button", { name: "Clear all progress" }));

  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();

  const focused = await page.evaluate(() => {
    const el = document.activeElement as HTMLElement | null;
    return { role: el?.getAttribute("role"), label: el?.getAttribute("aria-label") };
  });
  expect(focused.role).toBe("dialog");
  expect(focused.label).not.toBe("Dismiss");

  // And Enter therefore does not throw the dialog away before it is read.
  await page.keyboard.press("Enter");
  await expect(dialog).toBeVisible();
});
