import type { Route } from "@playwright/test";

/**
 * CORS headers a real cross-origin Groq response carries. Chromium and Firefox
 * accept a mocked answer without them; WebKit enforces CORS on mocked responses, so
 * without these every mocked answer is rejected there (NF-010).
 */
export const CORS_HEADERS = {
  "access-control-allow-origin": "*",
  "access-control-allow-headers": "authorization, content-type",
  "access-control-allow-methods": "POST, OPTIONS",
};

/** Answers a CORS preflight and returns true, so the caller does not count it as a request. */
export function answerPreflight(route: Route): boolean {
  if (route.request().method() !== "OPTIONS") return false;
  void route.fulfill({ status: 204, headers: CORS_HEADERS });
  return true;
}
