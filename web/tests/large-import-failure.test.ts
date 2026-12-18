import { describe, expect, it, vi } from "vitest";
import "fake-indexeddb/auto";
import { DeutschFlowDB } from "@/lib/db/schema";
import { importLibrary } from "@/lib/db/backup";

/**
 * A large import that fails part-way must leave the library exactly as it was
 * (Round 4): one transaction, so no half-imported state. The failure is injected
 * into a late table write after thousands of cards were already staged.
 */
const uuid = (p: number, n: number) => `${p}0000000-0000-4000-8000-${n.toString(16).padStart(12, "0")}`;
function archive(cards: number) {
  const vocabulary = Array.from({ length: cards }, (_, i) => ({
    id: i + 1, germanText: `Wort${i}`, germanTextKey: `wort${i}`, englishTranslation: `word ${i}`, timestamp: 1_700_000_000_000 + i,
    exampleSentence: "", article: "die", plural: "", conjugation: "", synonyms: "", antonyms: "", nextReview: 0, interval: 0,
    easeFactor: 2.5, reviewCount: 0, remoteId: uuid(1, i + 1), lastModifiedAt: 1_700_000_100_000,
  }));
  const reviewEvents = vocabulary.map((v, i) => ({
    id: i + 1, vocabularyId: v.id, rating: "GOOD", scheduledDays: 1, actualDays: 1, reviewedAtTimestamp: 1_700_000_200_000 + i,
    isExtraPractice: false, remoteId: uuid(2, i + 1),
  }));
  return { format: "deutschflow-library", version: 4, exportedAt: "2026-12-01T00:00:00.000Z", vocabulary, transcripts: [], userStats: [], activityLog: [], reviewEvents, roleplayMessages: [] };
}

describe("large import failure", () => {
  it("rolls back every table when a late write fails after 5,000 cards were staged", async () => {
    const db = new DeutschFlowDB(`large-fail-${Date.now()}`);
    await db.open();
    await db.vocabulary.add({ germanText: "Vorhanden", germanTextKey: "vorhanden", englishTranslation: "existing", timestamp: 1, exampleSentence: "", article: "", plural: "", conjugation: "", synonyms: "", antonyms: "", nextReview: 0, interval: 0, easeFactor: 2.5, reviewCount: 0, remoteId: uuid(9, 1), lastModifiedAt: 1 } as never);
    const spy = vi.spyOn(db.reviewEvents, "add").mockImplementation(() => Promise.reject(new Error("injected failure")) as never);
    const bulk = vi.spyOn(db.reviewEvents, "bulkAdd").mockImplementation(() => Promise.reject(new Error("injected failure")) as never);
    await expect(importLibrary(db, archive(5_000))).rejects.toBeTruthy();
    spy.mockRestore(); bulk.mockRestore();
    expect(await db.vocabulary.count()).toBe(1);
    expect(await db.reviewEvents.count()).toBe(0);
    // And the same library imports cleanly afterwards: nothing was left locked or half-written.
    await importLibrary(db, archive(5_000));
    expect(await db.vocabulary.count()).toBe(5_001);
    expect(await db.reviewEvents.count()).toBe(5_000);
  }, 120_000);
});
