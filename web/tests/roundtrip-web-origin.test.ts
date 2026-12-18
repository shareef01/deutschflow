import { describe, expect, it } from "vitest";
import "fake-indexeddb/auto";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { DeutschFlowDB } from "@/lib/db/schema";
import { exportEncryptedLibrary, exportLibrary, importLibrary } from "@/lib/db/backup";

/**
 * Web -> Android -> Web (Round 4). Phase "seed" writes archives from a web-origin
 * library; Android (tools/roundtrip/run.sh) imports them into its own library and
 * exports; phase "verify" imports Android's files back into web and checks canonical
 * semantic content (identity by remoteId, never by timestamps or ciphertext bytes).
 */
const DIR = process.env.ROUNDTRIP_DIR;
const PHASE = process.env.ROUNDTRIP_PHASE;
const PASS = "round-trip-test-passphrase";
const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
let n = 0;
const fresh = async () => { const d = new DeutschFlowDB(`rt-origin-${Date.now()}-${n++}`); await d.open(); return d; };
const later = 1_900_000_000_000;

const card = (i: number, over: Record<string, unknown>) => ({
  germanText: "x", germanTextKey: "x", englishTranslation: "x", timestamp: 1_800_000_000_000 + i, exampleSentence: "", article: "none",
  plural: "", conjugation: "", synonyms: "", antonyms: "", nextReview: 0, interval: 0, easeFactor: 2.5, reviewCount: 0,
  remoteId: uuid(i), lastModifiedAt: later, ...over,
});

async function seedWebLibrary(db: DeutschFlowDB) {
  await db.vocabulary.bulkAdd([
    card(301, { germanText: "Zug", germanTextKey: "zug", englishTranslation: "train", article: "der", plural: "Züge", exampleSentence: "Der Zug kommt.", interval: 4, reviewCount: 2, nextReview: 1_900_100_000_000 }),
    card(302, { germanText: "Ärger", germanTextKey: "aerger", englishTranslation: "trouble", article: "der", exampleSentence: "Das gibt Ärger." }),
    // Overlaps Android's original cards (same remoteId), newer on the web side:
    card(5, { germanText: "Straße", germanTextKey: "strasse", englishTranslation: "street", article: "none", plural: "Straßen" }),   // sentinel must not erase Android's real "die"
    card(8, { germanText: "essen", germanTextKey: "essen", englishTranslation: "to eat", article: "der" }),                         // real article propagates
    card(3, { germanText: "See", germanTextKey: "see", englishTranslation: "lake", article: "der", exampleSentence: "" }),           // blank example must not clear
  ] as never);
  const zug = (await db.vocabulary.where("remoteId").equals(uuid(301)).first())!;
  const aerger = (await db.vocabulary.where("remoteId").equals(uuid(302)).first())!;
  await db.reviewEvents.bulkAdd([
    { vocabularyId: zug.id, rating: "GOOD", scheduledDays: 1, actualDays: 1, reviewedAtTimestamp: later, isExtraPractice: false, remoteId: uuid(401) },
    { vocabularyId: zug.id, rating: "EASY", scheduledDays: 3, actualDays: 4, reviewedAtTimestamp: later + 86_400_000, isExtraPractice: false, remoteId: uuid(402) },
    { vocabularyId: aerger.id, rating: "AGAIN", scheduledDays: 1, actualDays: 1, reviewedAtTimestamp: later, isExtraPractice: true, remoteId: uuid(403) },
  ] as never);
}

describe.skipIf(!DIR || PHASE !== "seed")("web-origin seed", () => {
  it("writes plain and encrypted archives", async () => {
    const db = await fresh();
    await seedWebLibrary(db);
    writeFileSync(join(DIR as string, "web-seed.json"), JSON.stringify(await exportLibrary(db)));
    writeFileSync(join(DIR as string, "web-seed.enc.json"), await exportEncryptedLibrary(db, PASS));
  });
});

describe.skipIf(!DIR || PHASE !== "verify")("web-origin verify", () => {
  for (const [file, pass] of [["android-after-web.json", undefined], ["android-after-web.enc.json", PASS]] as const) {
    it(`web re-imports Android's ${file} with identity, articles and review links intact`, async () => {
      const text = readFileSync(join(DIR as string, file), "utf8");
      const db = await fresh();
      await seedWebLibrary(db);                                   // the web library as it was before the trip
      const before = await db.vocabulary.count();
      await importLibrary(db, pass ? text : JSON.parse(text), pass);

      const all = await db.vocabulary.toArray();
      const by = new Map(all.map((v) => [v.remoteId, v]));
      expect(all.length).toBe(before + 6);                        // Android holds 11 cards; 5 of them (3, 5, 8, 301, 302) the web side already had, so 6 are new here
      expect(by.get(uuid(5))!.article).toBe("die");               // Android's real article survived the web sentinel, and web kept it
      expect(by.get(uuid(8))!.article).toBe("der");               // the web correction propagated through Android and back
      expect(by.get(uuid(3))!.exampleSentence).toBe("Der See ist kalt."); // Android's example survived the web blank
      expect(by.get(uuid(301))).toMatchObject({ germanText: "Zug", article: "der", exampleSentence: "Der Zug kommt.", interval: 4, reviewCount: 2 });
      // Review history stays attached to the right card.
      const events = await db.reviewEvents.toArray();
      const owner = (r: number) => all.find((v) => v.id === events.find((e) => e.remoteId === uuid(r))!.vocabularyId)!.remoteId;
      expect([owner(401), owner(402), owner(403)]).toEqual([uuid(301), uuid(301), uuid(302)]);
      expect(owner(100)).toBe(uuid(1));                           // Android's own history arrived on its card
      // Idempotent.
      const counts = [await db.vocabulary.count(), await db.reviewEvents.count()];
      await importLibrary(db, pass ? text : JSON.parse(text), pass);
      expect([await db.vocabulary.count(), await db.reviewEvents.count()]).toEqual(counts);
    });
  }

  it("rejects a wrong passphrase and a truncated file without changing the library", async () => {
    const enc = readFileSync(join(DIR as string, "android-after-web.enc.json"), "utf8");
    const db = await fresh();
    await seedWebLibrary(db);
    const snapshot = JSON.stringify(await exportLibrary(db), (k, v) => (k === "exportedAt" ? undefined : v));
    await expect(importLibrary(db, enc, "wrong-passphrase")).rejects.toBeTruthy();
    await expect(importLibrary(db, enc.slice(0, Math.floor(enc.length / 2)), PASS)).rejects.toBeTruthy();
    expect(JSON.stringify(await exportLibrary(db), (k, v) => (k === "exportedAt" ? undefined : v))).toBe(snapshot);
  });
});
