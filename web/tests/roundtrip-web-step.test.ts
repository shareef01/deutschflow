import { describe, expect, it } from "vitest";
import "fake-indexeddb/auto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { DeutschFlowDB } from "@/lib/db/schema";
import { exportEncryptedLibrary, exportLibrary, importLibrary } from "@/lib/db/backup";

/**
 * Web half of the Android -> web -> Android round trip (Round 3, Priority D). Runs
 * only under tools/roundtrip/run.sh (ROUNDTRIP_DIR set), which supplies an archive
 * written by the real Android BackupManager. It imports that archive with the real
 * web importer, applies controlled edits through the web database, and exports with
 * the real web exporter for the Android importer to read back.
 */
const DIR = process.env.ROUNDTRIP_DIR;
const PASS = "round-trip-test-passphrase";
const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
let n = 0;
const fresh = async () => { const d = new DeutschFlowDB(`roundtrip-${Date.now()}-${n++}`); await d.open(); return d; };

describe.skipIf(!DIR)("round trip: web step", () => {
  it("imports the Android archives (plain and encrypted), edits, and exports", async () => {
    const dir = DIR as string;
    const plain = JSON.parse(readFileSync(join(dir, "android-seed.json"), "utf8"));
    const enc = readFileSync(join(dir, "android-seed.enc.json"), "utf8");
    expect(plain.version).toBe(4);

    const db = await fresh();
    await importLibrary(db, plain);
    const dbEnc = await fresh();
    await importLibrary(dbEnc, enc, PASS);

    // Same data through both formats.
    const a = await exportLibrary(db);
    const b = await exportLibrary(dbEnc);
    const key = (x: { vocabulary: { remoteId: string }[] }) => x.vocabulary.map((v) => v.remoteId).sort();
    expect(key(a as never)).toEqual(key(b as never));
    expect(a.vocabulary.length).toBe(9);
    expect(a.reviewEvents?.length).toBe(3);
    expect(a.roleplayMessages?.length).toBe(4);
    // Duplicate spellings stay separate senses with their own ids.
    expect((a.vocabulary as { germanText: string; remoteId: string }[]).filter((v) => v.germanText === "Bank").map((v) => v.remoteId).sort()).toEqual([uuid(1), uuid(2)]);
    // Re-importing the same archive changes nothing.
    await importLibrary(db, plain);
    expect(await db.vocabulary.count()).toBe(9);
    expect(await db.reviewEvents.count()).toBe(3);

    // Controlled edits, all newer than anything Android wrote.
    const later = 1_900_000_000_000;
    const byId = async (i: number) => (await db.vocabulary.where("remoteId").equals(uuid(i)).first())!;
    const bank = await byId(1);
    await db.vocabulary.update(bank.id!, { exampleSentence: "", lastModifiedAt: later });              // blank under additive merge
    const lake = await byId(3);
    await db.vocabulary.update(lake.id!, { englishTranslation: "lake (inland)", lastModifiedAt: later }); // real metadata change
    const street = await byId(5);
    await db.vocabulary.update(street.id!, { article: "none", lastModifiedAt: later });                // sentinel must not erase
    const essen = await byId(8);
    await db.vocabulary.update(essen.id!, { article: "das", lastModifiedAt: later });                  // real article propagates
    await db.vocabulary.add({
      germanText: "Bank", germanTextKey: bank.germanTextKey, englishTranslation: "data bank", article: "die", plural: "Banken",
      exampleSentence: "", conjugation: "", synonyms: "", antonyms: "", timestamp: later, nextReview: 0, interval: 0,
      easeFactor: 2.5, reviewCount: 0, remoteId: uuid(10), lastModifiedAt: later,
    } as never);
    await db.reviewEvents.add({
      vocabularyId: lake.id!, rating: "GOOD", scheduledDays: 1, actualDays: 1, reviewedAtTimestamp: later,
      isExtraPractice: false, remoteId: uuid(110),
    } as never);

    writeFileSync(join(dir, "web-modified.json"), JSON.stringify(await exportLibrary(db)));
    writeFileSync(join(dir, "web-modified.enc.json"), await exportEncryptedLibrary(db, PASS));
    const expected = {
      note: "What the Android library must hold after importing web-modified.* on top of its own original data.",
      vocabularyCount: 10 + 0, // 9 originals + the new third Bank sense (the unrelated local card is extra)
      cards: {
        [uuid(1)]: { exampleSentence: "Die Bank steht im Park." },
        [uuid(3)]: { englishTranslation: "lake (inland)" },
        [uuid(5)]: { article: "die" },
        [uuid(8)]: { article: "das" },
        [uuid(10)]: { englishTranslation: "data bank" },
      },
      reviewEventCount: 4,
    };
    writeFileSync(join(dir, "expected.json"), JSON.stringify(expected, null, 2));
    expect(existsSync(join(dir, "web-modified.enc.json"))).toBe(true);
  });
});
