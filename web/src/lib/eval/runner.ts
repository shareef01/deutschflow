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

const normalize = (s: string) =>
  s.normalize("NFC").toLowerCase().replace(/[.!?"'`*]/g, "").replace(/\s+/g, " ").trim();

const TASKS = ["article", "plural", "case-of-phrase", "translate", "contains-all"] as const;
const CATEGORIES = ["article-gender", "plural", "grammar-case", "separable-verb", "reflexive-verb", "preposition-case", "translation", "ambiguity", "cefr-roleplay"] as const;
const CEFR = ["A1", "A2", "B1", "B2", "C1", "C2"] as const;
const ID_PATTERN = /^[a-z0-9-]+$/;
const isNonBlankString = (v: unknown): v is string => typeof v === "string" && v.trim().length > 0;

/** A calendar date (YYYY-MM-DD) or full ISO timestamp that actually exists. */
function isRealIsoDate(v: unknown): boolean {
  if (typeof v !== "string") return false;
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2}))?$/.exec(v);
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const probe = new Date(Date.UTC(y, mo - 1, d));
  return probe.getUTCFullYear() === y && probe.getUTCMonth() === mo - 1 && probe.getUTCDate() === d && !Number.isNaN(Date.parse(v));
}

/**
 * Runtime validation, kept in step with contracts/linguistic-evaluation/schema.json. It checks
 * SHAPE and provenance bookkeeping; it cannot prove that a human reviewed anything: `reviewer`
 * and `source` are free text, so "verified" means "someone asserted it", and the owner's review
 * of the cases is the real gate (docs/audits). Fails before any provider is invoked.
 */
export function validateCaseSet(set: unknown): asserts set is EvalCaseSet {
  if (!set || typeof set !== "object") throw new Error("Case set must be an object.");
  const s = set as { schemaVersion?: unknown; cases?: unknown };
  if (s.schemaVersion !== 1) throw new Error("Unsupported evaluation schema version.");
  if (!Array.isArray(s.cases)) throw new Error("cases must be an array.");
  const ids = new Set<string>();
  for (const raw of s.cases as unknown[]) {
    const c = raw as Partial<EvalCase> | null;
    if (!c || typeof c !== "object") throw new Error("Every case must be an object.");
    if (typeof c.id !== "string" || !ID_PATTERN.test(c.id)) throw new Error(`Invalid case id: ${String(c.id)}`);
    if (ids.has(c.id)) throw new Error(`Duplicate case id: ${c.id}`);
    ids.add(c.id);
    if (!(CATEGORIES as readonly unknown[]).includes(c.category)) throw new Error(`${c.id}: unsupported category`);
    if (!(TASKS as readonly unknown[]).includes(c.task)) throw new Error(`${c.id}: unsupported task`);
    if (c.cefr !== undefined && !(CEFR as readonly unknown[]).includes(c.cefr)) throw new Error(`${c.id}: invalid cefr`);
    if (!isNonBlankString(c.input)) throw new Error(`${c.id}: input must be a non-empty string`);
    const accepted = c.expected && typeof c.expected === "object" ? (c.expected as { accepted?: unknown }).accepted : undefined;
    if (!Array.isArray(accepted) || accepted.length === 0) throw new Error(`${c.id}: no accepted answers`);
    for (const a of accepted) {
      // Meaningful after the scorer's own normalisation: punctuation-only would accept "" or "!".
      if (typeof a !== "string" || normalize(a).length === 0) throw new Error(`${c.id}: accepted answers must be non-blank strings`);
    }
    const p = c.provenance as Partial<EvalCase["provenance"]> | undefined;
    if (!p || typeof p !== "object") throw new Error(`${c.id}: provenance is required`);
    if (!isNonBlankString(p.source)) throw new Error(`${c.id}: provenance.source is required`);
    if (p.synthetic !== undefined && typeof p.synthetic !== "boolean") throw new Error(`${c.id}: provenance.synthetic must be a boolean`);
    if (p.status === "verified") {
      if (!isNonBlankString(p.reviewer)) throw new Error(`${c.id}: verified cases need a reviewer`);
      if (!isRealIsoDate(p.reviewedAt)) throw new Error(`${c.id}: verified cases need a valid ISO reviewedAt`);
      if (MODEL_SOURCE.test(p.source)) throw new Error(`${c.id}: a model cannot be the ground truth for a verified case`);
    } else if (p.status === "draft") {
      if (p.reviewedAt !== undefined && !isRealIsoDate(p.reviewedAt)) throw new Error(`${c.id}: reviewedAt is not a valid ISO date`);
    } else {
      throw new Error(`${c.id}: unknown status`);
    }
  }
}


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
    default:
      return false;   // unreachable for a validated set; a boolean, never undefined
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
