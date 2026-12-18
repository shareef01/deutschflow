import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import "fake-indexeddb/auto";
import { DeutschFlowDB } from "@/lib/db/schema";
import { importLibrary } from "@/lib/db/backup";

/** Reads the same contracts/backup-merge-fixtures.json as Android's BackupMergeContractTest. */
const fx = JSON.parse(readFileSync(join(__dirname, "..", "..", "contracts", "backup-merge-fixtures.json"), "utf8")) as {
  remoteId: string; germanText: string; englishTranslation: string;
  cases: { name: string; local: Record<string, string | number>; incoming: Record<string, string | number>; expect: Record<string, string> }[];
};

let n = 0;
describe("shared backup merge contract (web side)", () => {
  for (const c of fx.cases) {
    it(c.name, async () => {
      const db = new DeutschFlowDB(`merge-contract-${Date.now()}-${n++}`);
      await db.open();
      const base = {
        germanText: fx.germanText, englishTranslation: fx.englishTranslation, remoteId: fx.remoteId,
        conjugation: "", synonyms: "", antonyms: "", timestamp: 1000, nextReview: 0, interval: 0, easeFactor: 2.5, reviewCount: 0,
      };
      await db.vocabulary.add({ ...base, ...c.local, germanTextKey: "haus" } as never);
      const row = { ...base, ...c.incoming };
      const archive = { format: "deutschflow-library", version: 4, vocabulary: [row], transcripts: [], userStats: [], activityLog: [], reviewEvents: [], roleplayMessages: [] };
      await importLibrary(db, archive as never);
      await importLibrary(db, archive as never); // idempotent
      const rows = await db.vocabulary.toArray();
      expect(rows).toHaveLength(1);
      for (const [k, v] of Object.entries(c.expect)) expect((rows[0] as unknown as Record<string, string>)[k]).toBe(v);
      db.close();
    });
  }
});
