import { expect, type Page } from "@playwright/test";

/**
 * Types into the Transcript screen's sentence field and waits until the app has it.
 *
 * The field is in the server's HTML, so it can be filled before React has taken over
 * the page. React then resets it to its own empty value: the text is gone, and Enter
 * sends nothing. Translate is enabled only when the app itself holds the text, so
 * retry until it is.
 */
export async function typeSentence(page: Page, text: string) {
  const input = page.getByLabel("Type a German sentence", { exact: true });
  await expect(async () => {
    await input.fill(text);
    await expect(page.getByRole("button", { name: "Translate", exact: true })).toBeEnabled({ timeout: 1_000 });
  }).toPass({ timeout: 15_000 });
  return input;
}
