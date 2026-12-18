import { describe, expect, it } from "vitest";
import "fake-indexeddb/auto";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { DeutschFlowDB } from "@/lib/db/schema";
import { exportLibrary, importLibrary } from "@/lib/db/backup";

/**
 * Hand-written archives in the shapes older versions of the format allowed (no
 * remoteId, no lastModifiedAt, no review events at v1, no xpAwards before v3), read by
 * the real importer. The same files are read by the Android importer in
 * LegacyArchivesAndroidTest. They are NOT output of the current serializer, which is
 * the point. Versions covered: 1, 2, 3. Version 4 is the current format and 5 the
 * legacy-XP variant, both covered elsewhere; no other version exists.
 */
const dir = join(__dirname, "../../contracts/legacy-archives");
let n = 0;
for (const version of [1, 2, 3] as const) {
  describe(`legacy archive v${version}`, () => {
    const archive = JSON.parse(readFileSync(join(dir, `v${version}.json`), "utf8"));
    it("imports, keeps German text and articles, assigns identities, and is idempotent", async () => {
      const db = new DeutschFlowDB(`legacy-${version}-${n++}`);
      await importLibrary(db, archive);
      const cards = await db.vocabulary.toArray();
      expect(cards.map((c) => c.germanText).sort()).toEqual(["Mädchen", "Straße", "essen"]);
      expect(cards.find((c) => c.germanText === "Straße")!.article).toBe("die");
      expect(cards.every((c) => /^[0-9a-f-]{36}$/.test(c.remoteId))).toBe(true);
      expect(await db.transcripts.count()).toBe(1);
      const again = [await db.vocabulary.count(), await db.transcripts.count()];
      await importLibrary(db, archive);
      expect([await db.vocabulary.count(), await db.transcripts.count()]).toEqual(again);
      // And the library it produced round-trips through the current format.
      const out = await exportLibrary(db);
      expect(out.version).toBe(4);
      const db2 = new DeutschFlowDB(`legacy-${version}-${n++}`);
      await importLibrary(db2, JSON.parse(JSON.stringify(out)));
      expect(await db2.vocabulary.count()).toBe(3);
    });
  });
}
