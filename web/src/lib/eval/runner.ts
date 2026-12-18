/**
 * Provider-independent linguistic evaluation runner (schema v1, see
 * contracts/linguistic-evaluation). It scores strings against independently
 * sourced expectations. It never calls a model itself: callers supply `provider`.
 */
export interface EvalCase {
  id: string;
  category: string;
  task: "article" | "plural" | "case-of-phrase" | "translate" | "contains-all";
  cefr?: string;
  input: string;
  expected: { accepted: string[] };
  provenance: { status: "draft" | "verified"; source: string; synthetic?: boolean; reviewer?: string; reviewedAt?: string };
}

export interface EvalCaseSet {
  schemaVersion: 1;
  cases: EvalCase[];
}

export type Provider = (c: EvalCase) => Promise<string>;

export interface CaseResult {
  id: string;
  category: string;
  status: "draft" | "verified";
  passed: boolean;
  error?: string;
}

export interface EvalReport {
  results: CaseResult[];
  /** Pass rate over verified cases only; null when there are none. */
  authoritative: { cases: number; passed: number; rate: number } | null;
  /** Pass rate over draft cases, for development feedback only. */
  draft: { cases: number; passed: number; rate: number } | null;
}

// Substring match on purpose: "ChatGPT" and "Claude-3" must not slip past a word boundary.
// A false positive only forces a clearer source description, which is the safe direction.
const MODEL_SOURCE = /gpt|claude|anthropic|openai|llama|groq|gemini|mistral|deepseek|qwen|copilot|bard|\bmodel\b|\bllm\b|ai[- ]generated/i;

export function validateCaseSet(set: unknown): asserts set is EvalCaseSet {
  if (!set || typeof set !== "object") throw new Error("Case set must be an object.");
  const s = set as { schemaVersion?: unknown; cases?: unknown };
  if (s.schemaVersion !== 1) throw new Error("Unsupported evaluation schema version.");
  if (!Array.isArray(s.cases)) throw new Error("cases must be an array.");
  const ids = new Set<string>();
  for (const raw of s.cases as EvalCase[]) {
    if (!raw?.id || ids.has(raw.id)) throw new Error(`Missing or duplicate case id: ${raw?.id}`);
    ids.add(raw.id);
    if (!raw.expected?.accepted?.length) throw new Error(`${raw.id}: no accepted answers`);
    const p = raw.provenance;
    if (!p || !p.source) throw new Error(`${raw.id}: provenance.source is required`);
    if (p.status === "verified") {
      if (!p.reviewer || !p.reviewedAt) throw new Error(`${raw.id}: verified cases need reviewer and reviewedAt`);
      if (MODEL_SOURCE.test(p.source)) throw new Error(`${raw.id}: a model cannot be the ground truth for a verified case`);
    } else if (p.status !== "draft") {
      throw new Error(`${raw.id}: unknown status`);
    }
  }
}

const normalize = (s: string) =>
  s.normalize("NFC").toLowerCase().replace(/[.!?"'`*]/g, "").replace(/\s+/g, " ").trim();

const escapeRegExp = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
/** Whole-word containment, Unicode aware, so "aufstehen" is not found inside "verstehenaufstehenden". */
function containsWord(text: string, word: string): boolean {
  return new RegExp(`(^|[^\\p{L}\\p{N}])${escapeRegExp(word)}($|[^\\p{L}\\p{N}])`, "u").test(text);
}

/** Scores one answer. Article/plural/case need an exact normalized match; translations accept listed variants; contains-all needs every accepted token. */
export function scoreAnswer(c: EvalCase, answer: string): boolean {
  const got = normalize(answer);
  const accepted = c.expected.accepted.map(normalize);
  switch (c.task) {
    case "article":
    case "plural":
    case "case-of-phrase":
    case "translate":
      return accepted.includes(got);
    case "contains-all":
      return accepted.every((a) => containsWord(got, a));
  }
}

export async function runEvaluation(set: EvalCaseSet, provider: Provider): Promise<EvalReport> {
  validateCaseSet(set);
  const results: CaseResult[] = [];
  for (const c of set.cases) {
    try {
      const answer = await provider(c);
      results.push({ id: c.id, category: c.category, status: c.provenance.status, passed: typeof answer === "string" && scoreAnswer(c, answer) });
    } catch (e) {
      results.push({ id: c.id, category: c.category, status: c.provenance.status, passed: false, error: e instanceof Error ? e.name : "error" });
    }
  }
  const rate = (status: "draft" | "verified") => {
    const subset = results.filter((r) => r.status === status);
    if (subset.length === 0) return null;
    const passed = subset.filter((r) => r.passed).length;
    return { cases: subset.length, passed, rate: passed / subset.length };
  };
  return { results, authoritative: rate("verified"), draft: rate("draft") };
}
