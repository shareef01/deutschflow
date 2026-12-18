import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { runEvaluation, scoreAnswer, validateCaseSet, type EvalCase, type EvalCaseSet } from "@/lib/eval/runner";

const seed = JSON.parse(readFileSync(join(__dirname, "../../contracts/linguistic-evaluation/seed-cases.json"), "utf8")) as EvalCaseSet;

describe("linguistic evaluation infrastructure (mocked provider only)", () => {
  it("the seed set is valid and entirely draft, so it yields no authoritative score", async () => {
    validateCaseSet(seed);
    expect(seed.cases.every((c) => c.provenance.status === "draft" && c.provenance.synthetic)).toBe(true);
    const oracle = async (c: EvalCase) => c.expected.accepted[0];
    const report = await runEvaluation(seed, oracle);
    expect(report.authoritative).toBeNull();
    expect(report.draft).toMatchObject({ cases: seed.cases.length, passed: seed.cases.length, rate: 1 });
  });

  it("scores wrong, empty and throwing providers as failures, not crashes", async () => {
    const wrong = await runEvaluation(seed, async () => "banana");
    expect(wrong.draft?.passed).toBe(0);
    const failing = await runEvaluation(seed, async () => { throw new Error("network"); });
    expect(failing.results.every((r) => !r.passed && r.error === "Error")).toBe(true);
  });

  it("keeps verified and draft scores separate", async () => {
    const set: EvalCaseSet = {
      schemaVersion: 1,
      cases: [
        { ...seed.cases[0], id: "v1", provenance: { status: "verified", source: "Duden", reviewer: "A. Reviewer", reviewedAt: "2026-12-01" } },
        { ...seed.cases[1], id: "d1" },
      ],
    };
    const report = await runEvaluation(set, async (c) => (c.id === "v1" ? "der" : "wrong"));
    expect(report.authoritative).toEqual({ cases: 1, passed: 1, rate: 1 });
    expect(report.draft).toEqual({ cases: 1, passed: 0, rate: 0 });
  });

  it("refuses verified cases without a reviewer or sourced from a model", () => {
    const base = seed.cases[0];
    expect(() => validateCaseSet({ schemaVersion: 1, cases: [{ ...base, provenance: { status: "verified", source: "Duden" } }] })).toThrow(/reviewer/);
    expect(() =>
      validateCaseSet({ schemaVersion: 1, cases: [{ ...base, provenance: { status: "verified", source: "GPT answer", reviewer: "x", reviewedAt: "2026-01-01" } }] }),
    ).toThrow(/model/);
    expect(() => validateCaseSet({ schemaVersion: 1, cases: [base, base] })).toThrow(/duplicate/i);
    expect(() => validateCaseSet({ schemaVersion: 2, cases: [] })).toThrow();
  });

  it("scoring normalizes case and punctuation but does not accept wrong articles", () => {
    const art = seed.cases.find((c) => c.id === "art-tisch")!;
    expect(scoreAnswer(art, " Der. ")).toBe(true);
    expect(scoreAnswer(art, "die")).toBe(false);
    const sep = seed.cases.find((c) => c.id === "sep-aufstehen")!;
    expect(scoreAnswer(sep, "Aufstehen")).toBe(true);
  });
});
