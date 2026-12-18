# Credential-free demo: design only (DF-018)

Goal: let a visitor try translation, library, study and roleplay without the site password, a Groq key, or real data. Not implemented; this is a proposal for review.

- **Separate surface.** A static route group `/demo` (or a separate Vercel project) that is not behind the access gate. The private deployment keeps its gate unchanged; the gate's allowlist gains only `/demo` and its static assets.
- **No real storage.** Use an in-memory Dexie instance (`new DeutschFlowDB("demo-" + random)` deleted on unload) or the same schema under a separate database name, seeded from a checked-in synthetic fixture (about 40 cards, a few transcripts). Never read or write the real `deutschflow` database. The demo cannot see the vault, since it never calls `getOrCreateKey`.
- **Mocked AI.** Replace `fetch` to `api.groq.com` with a deterministic local responder returning canned answers for a fixed list of example sentences and words, using the existing response shapes; anything else returns a clear "demo only" message. No network egress, no key field.
- **No speech services.** Typed input only; speech and TTS buttons hidden, with the same copy as the unsupported-speech fallback.
- **Labelling.** A persistent banner "Demo with sample data. Nothing is saved or sent." and `noindex`.
- **Tests.** Playwright: demo reachable unauthenticated; no request leaves the origin (route-abort everything else); real database untouched; gate still blocks every other route.
- **Risks.** Divergence of mocked answers from real behavior (mitigate by deriving fixtures from the parser tests); accidental gate bypass (mitigate with an explicit allowlist test).
