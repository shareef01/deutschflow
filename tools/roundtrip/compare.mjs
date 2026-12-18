// Compares the Android library after the round trip with the expectations written by
// the web step. Compares normalized semantic fields, never raw bytes or timestamps.
import { readFileSync } from "node:fs";
import { join } from "node:path";
const dir = process.argv[2];
const expected = JSON.parse(readFileSync(join(dir, "expected.json"), "utf8"));
let failures = 0;
const fail = (m) => { failures++; console.log("FAIL", m); };
for (const file of ["android-final.json"]) {
  const a = JSON.parse(readFileSync(join(dir, file), "utf8"));
  const cards = new Map(a.vocabulary.map((v) => [v.remoteId, v]));
  // 10 round-trip cards plus the unrelated local card added by the test.
  if (a.vocabulary.length !== expected.vocabularyCount + 1) fail(`${file}: ${a.vocabulary.length} cards, expected ${expected.vocabularyCount + 1}`);
  for (const [id, want] of Object.entries(expected.cards)) {
    const got = cards.get(id);
    if (!got) { fail(`${file}: card ${id} missing`); continue; }
    for (const [k, v] of Object.entries(want)) if (got[k] !== v) fail(`${file}: ${id}.${k} = ${JSON.stringify(got[k])}, expected ${JSON.stringify(v)}`);
  }
  if (a.reviewEvents.length !== expected.reviewEventCount) fail(`${file}: ${a.reviewEvents.length} review events, expected ${expected.reviewEventCount}`);
  // Every review event must still point at the card that owned it.
  const idToRemote = new Map(a.vocabulary.map((v) => [v.id, v.remoteId]));
  const owner = Object.fromEntries(a.reviewEvents.map((e) => [e.remoteId, idToRemote.get(e.vocabularyId)]));
  for (const i of [100, 101, 102]) if (owner[`00000000-0000-4000-8000-${String(i).padStart(12, "0")}`] !== "00000000-0000-4000-8000-000000000001") fail(`event ${i} not attached to card 1`);
  if (owner["00000000-0000-4000-8000-000000000110"] !== "00000000-0000-4000-8000-000000000003") fail("web review event not attached to the lake sense");
  const bankSenses = a.vocabulary.filter((v) => v.germanText === "Bank").length;
  if (bankSenses !== 3) fail(`${file}: ${bankSenses} Bank senses, expected 3`);
  if (a.transcripts.length !== 2) fail(`${file}: ${a.transcripts.length} transcripts, expected 2`);
  if (a.roleplayMessages.length !== 4) fail(`${file}: ${a.roleplayMessages.length} roleplay messages, expected 4`);
  const nullTr = a.roleplayMessages.filter((m) => m.translation === null).length;
  if (nullTr !== 1) fail(`${file}: ${nullTr} null roleplay translations, expected 1`);
  if (a.activityLog.length !== 2) fail(`${file}: ${a.activityLog.length} activity days, expected 2`);
  const sample = a.vocabulary.find((v) => v.remoteId === "00000000-0000-4000-8000-000000000005");
  if (sample?.germanText !== "Straße") fail("Unicode German text altered");
}
console.log(failures === 0 ? "COMPARE OK" : `COMPARE FAILED (${failures})`);
process.exit(failures === 0 ? 0 : 1);
