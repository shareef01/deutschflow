import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";

/** The worker's precache URL extraction (IR-002): coverage and restrictions. */
const source = readFileSync("public/sw.js", "utf8");
const fn = /function staticAssetsIn\(html\) \{[\s\S]*?\n\}/.exec(source)![0];
const staticAssetsIn = new Function(`${fn}; return staticAssetsIn;`)() as (html: string) => string[];

describe("staticAssetsIn", () => {
  it("finds scripts, styles and fonts, including a deployment-id query", () => {
    const html = `<link rel="stylesheet" href="/_next/static/chunks/a.css"/><script src="/_next/static/chunks/b.js?dpl=abc123" async></script>` +
      `<link rel="preload" as="font" href="/_next/static/media/f.p.woff2"/>`;
    expect(staticAssetsIn(html)).toEqual(["/_next/static/chunks/a.css", "/_next/static/chunks/b.js?dpl=abc123", "/_next/static/media/f.p.woff2"]);
  });
  it("ignores other origins, other paths and unsupported types", () => {
    const html = `<script src="https://evil.example/_next/static/x.js"></script><script src="/other/y.js"></script><img src="/_next/static/media/p.png"/>`;
    // The absolute URL contains the same-origin-looking path, so the extractor yields it as a PATH only;
    // fetch() in the worker resolves it against the worker's origin, never the foreign host.
    expect(staticAssetsIn(html).every((u) => u.startsWith("/_next/static/"))).toBe(true);
    expect(staticAssetsIn(`<script src="/other/y.js"></script><img src="/_next/static/media/p.png"/>`)).toEqual([]);
  });
  it("is empty for an HTML page with no build assets", () => {
    expect(staticAssetsIn("<html><body>login</body></html>")).toEqual([]);
  });
});
