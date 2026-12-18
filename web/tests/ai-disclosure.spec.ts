import { expect, test } from "@playwright/test";

/**
 * First-use disclosure (Round 3, Priority G): the data-flow statement sits beside the
 * API key field, and no request leaves for Groq merely from opening the app, visiting
 * Settings or saving a key.
 */
test.use({ serviceWorkers: "block" });

test("the AI data-flow disclosure is shown beside the key field, and nothing is sent until a feature is used", async ({ page }) => {
  const groqCalls: string[] = [];
  page.on("request", (r) => { if (r.url().includes("api.groq.com")) groqCalls.push(r.url()); });

  await page.goto("/settings");
  const disclosure = page.getByText(/sent directly from this browser to Groq/);
  await expect(disclosure).toBeVisible();
  await expect(page.getByText(/Nothing is sent to Groq until you use one of these features/)).toBeVisible();

  // The statement must be on the same screen as the key entry, not on a separate page.
  await expect(page.getByLabel(/Groq API key/i).first()).toBeVisible();

  for (const path of ["/transcript", "/study", "/practice", "/vocabulary", "/history", "/settings"]) {
    await page.goto(path);
  }
  expect(groqCalls).toEqual([]);
});
