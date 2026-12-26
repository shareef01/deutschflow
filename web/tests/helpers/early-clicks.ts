import { expect, type Page } from "@playwright/test";

/**
 * First clicks on a freshly loaded page.
 *
 * These controls are in the server's HTML, so they can be clicked before React has
 * taken over the page. That click is lost, so retry until the app has reacted.
 */

/** Opens the "Add a word" dialog on the Library screen. */
export async function openAddWord(page: Page) {
  const dialog = page.getByRole("dialog");
  await expect(async () => {
    // Once the dialog is open its backdrop covers the button, so do not click again.
    if (!(await dialog.isVisible())) {
      await page.getByRole("button", { name: "Add a word" }).click({ timeout: 1_000 });
    }
    await expect(dialog).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 15_000 });
}

/** Switches the UI to German on the Settings screen. */
export async function switchToGerman(page: Page) {
  // Exact: in German the speech option is called "Deutschland", which "Deutsch" also matches.
  const german = page.getByRole("radio", { name: "Deutsch", exact: true });
  await expect(async () => {
    // click(), not check(): an early click can leave the radio checked while the app
    // is still in English, and check() would then do nothing.
    await german.click({ timeout: 1_000 });
    await expect(page.locator("h1")).toHaveText("Einstellungen", { timeout: 1_000 });
  }).toPass({ timeout: 15_000 });
}
