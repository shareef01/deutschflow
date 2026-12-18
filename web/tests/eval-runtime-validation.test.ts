import { describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { runEvaluation, scoreAnswer, validateCaseSet, type EvalCase, type EvalCaseSet } from "@/lib/eval/runner";

const seed = JSON.parse(readFileSync(join(__dirname, "../../contracts/linguistic-evaluation/seed-cases.json"), "utf8")) as EvalCaseSet;
const good = seed.cases[0];
const withCase = (patch: Record<string, unknown>) => ({ schemaVersion: 1, cases: [{ ...good, ...patch }] });
const withProv = (patch: Record<string, unknown>) => withCase({ provenance: { ...good.provenance, ...patch } });
const verified = { status: "verified", source: "Duden", reviewer: "A. Reviewer", reviewedAt: "2026-12-01" };

describe("IR-004: runtime validation matches the schema and fails before any provider call", () => {
  it("rejects the reviewer's reproduction: unsupported task + invalid date + verified", async () => {
    const bad = withCase({ task: "unsupported-task", provenance: { status: "verified", source: "Textbook", reviewer: "Reviewer", reviewedAt: "not-a-date" } });
    expect(() => validateCaseSet(bad)).toThrow();
    const provider = vi.fn(async () => "x");
    await expect(runEvaluation(bad as never, provider)).rejects.toThrow();
    expect(provider).not.toHaveBeenCalled();
  });

  it.each([
    ["unsupported task", withCase({ task: "unsupported-task" }), /task/],
    ["unsupported category", withCase({ category: "nonsense" }), /category/],
    ["invalid cefr", withCase({ cefr: "Z9" }), /cefr/],
    ["blank input", withCase({ input: "   " }), /input/],
    ["numeric input", withCase({ input: 5 }), /input/],
    ["numeric id", withCase({ id: 7 }), /id/],
    ["uppercase / spaced id", withCase({ id: "Bad Id" }), /id/],
    ["accepted contains a number", withCase({ expected: { accepted: [5] } }), /accepted/],
    ["accepted contains an object", withCase({ expected: { accepted: [{}] } }), /accepted/],
    ["accepted contains null", withCase({ expected: { accepted: [null] } }), /accepted/],
    ["accepted contains blank", withCase({ expected: { accepted: ["  "] } }), /accepted/],
    ["accepted is punctuation only", withCase({ expected: { accepted: ["?!"] } }), /accepted/],
    ["accepted is a string, not an array", withCase({ expected: { accepted: "der" } }), /accepted/],
    ["provenance missing", withCase({ provenance: undefined }), /provenance/],
    ["blank source", withProv({ source: " " }), /source/],
    ["numeric source", withProv({ source: 3 }), /source/],
    ["unknown status", withProv({ status: "approved" }), /status/],
    ["synthetic not boolean", withProv({ synthetic: "yes" }), /synthetic/],
    ["verified without reviewer", withProv({ ...verified, reviewer: undefined }), /reviewer/],
    ["verified with blank reviewer", withProv({ ...verified, reviewer: "  " }), /reviewer/],
    ["verified with invalid date text", withProv({ ...verified, reviewedAt: "not-a-date" }), /reviewedAt/],
    ["verified with an impossible date", withProv({ ...verified, reviewedAt: "2026-02-31" }), /reviewedAt/],
    ["verified with a number as date", withProv({ ...verified, reviewedAt: 20261201 }), /reviewedAt/],
    ["verified, model as source", withProv({ ...verified, source: "ChatGPT" }), /model/],
    ["verified, model as source (Claude-3)", withProv({ ...verified, source: "Claude-3 output" }), /model/],
  ])("rejects %s", (_name, set, message) => {
    expect(() => validateCaseSet(set)).toThrow(message);
  });

  it("rejects duplicate ids and null/non-object cases", () => {
    expect(() => validateCaseSet({ schemaVersion: 1, cases: [good, good] })).toThrow(/Duplicate/);
    expect(() => validateCaseSet({ schemaVersion: 1, cases: [null] })).toThrow();
    expect(() => validateCaseSet({ schemaVersion: 1, cases: [42] })).toThrow();
  });

  it("accepts a well-formed verified case and a full timestamp, and the draft seed set", async () => {
    expect(() => validateCaseSet(withProv(verified))).not.toThrow();
    expect(() => validateCaseSet(withProv({ ...verified, reviewedAt: "2026-12-01T10:00:00Z" }))).not.toThrow();
    expect(() => validateCaseSet(seed)).not.toThrow();
  });

  it("every valid case scores to a real boolean and the report always carries passed", async () => {
    const report = await runEvaluation(seed, async () => "banana");
    expect(report.results.every((r) => typeof r.passed === "boolean")).toBe(true);
    expect(JSON.parse(JSON.stringify(report)).results.every((r: { passed?: unknown }) => "passed" in r)).toBe(true);
  });

  it("the 24 seed cases stay draft, so there is no authoritative score", async () => {
    expect(seed.cases).toHaveLength(24);
    expect(seed.cases.every((c) => c.provenance.status === "draft")).toBe(true);
    expect((await runEvaluation(seed, async (c) => c.expected.accepted[0])).authoritative).toBeNull();
  });
});

describe("limits of lexical scoring (documented, not fixed)", () => {
  // contains-all checks that words occur, not what the sentence means.
  const c: EvalCase = { ...good, task: "contains-all", expected: { accepted: ["gut", "morgen"] } };
  it("accepts a negated or contradictory answer that contains the words", () => {
    expect(scoreAnswer(c, "Es ist nicht gut, kein Morgen")).toBe(true);
  });
  it("rejects a correct answer that uses another inflection or synonym", () => {
    expect(scoreAnswer(c, "Guten Morgen")).toBe(false);
  });
});
