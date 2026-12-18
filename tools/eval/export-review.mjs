// Writes the evaluation cases as a CSV for a German-speaking reviewer. No model is called.
// Usage: node tools/eval/export-review.mjs [out.csv]
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const root = join(dirname(fileURLToPath(import.meta.url)), "../..");
const set = JSON.parse(readFileSync(join(root, "contracts/linguistic-evaluation/seed-cases.json"), "utf8"));
const q = (v) => `"${String(v ?? "").replaceAll('"', '""')}"`;
const rows = [["case_id", "category", "task", "cefr", "input", "accepted_answers", "source", "review_status", "reviewer_verdict (agree/disagree/unsure)", "reviewer_notes"]];
for (const c of set.cases) {
  rows.push([c.id, c.category, c.task, c.cefr, c.input, c.expected.accepted.join(" | "), c.provenance.source,
    c.provenance.status === "verified" ? `verified by ${c.provenance.reviewer}` : "DRAFT - unreviewed", "", ""]);
}
const out = process.argv[2] ?? "evaluation-review.csv";
writeFileSync(out, rows.map((r) => r.map(q).join(",")).join("\n") + "\n");
console.log(`${set.cases.length} cases written to ${out}`);
