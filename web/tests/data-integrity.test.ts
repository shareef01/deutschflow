import { afterEach, expect, it, vi } from "vitest";
import { DeutschFlowDB } from "@/lib/db/schema";
import { BACKUP_VERSION, exportLibrary, importLibrary, MAX_BACKUP_FILE_BYTES } from "@/lib/db/backup";
import { clearAllProgress, deleteTranscript, insertTranscript, restoreTranscript,
  rewardXp, saveVocabulary, updateTranscriptAnalysis } from "@/lib/db/repository";
import { recordReview, StaleReviewError } from "@/lib/db/review";
import { ReviewQuality } from "@/lib/ai/srs";

const databases: DeutschFlowDB[] = [];
function fresh(name = `integrity-${crypto.randomUUID()}`) {
  const db = new DeutschFlowDB(name);
  databases.push(db);
  return db;
}
async function seed(db: DeutschFlowDB, germanText = "Haus") {
  await saveVocabulary(db, { germanText, englishTranslation: "house" });
  return (await db.vocabulary.toArray())[0];
}

it("accepts the Android ease floor and rejects corrupt study metadata before writes", async () => {
  const source = fresh();
  const target = fresh();
  const word = await seed(source);
  const backup = await exportLibrary(source);
  await importLibrary(target, { ...backup, vocabulary: [{ ...word, easeFactor: Math.fround(1.3) }] });
  expect((await target.vocabulary.toArray())[0].easeFactor).toBe(1.3);

  await expect(importLibrary(target, {
    ...backup, vocabulary: [{ ...word, lastStudiedAt: Number.MAX_SAFE_INTEGER }],
  })).rejects.toThrow("Invalid lastStudiedAt timestamp");
  expect((await target.vocabulary.toArray())[0].easeFactor).toBe(1.3);
});

it("merges same-day independent XP while deduping shared awards and repeated imports", async () => {
  const base = fresh();
  const a = fresh();
  const b = fresh();
  vi.setSystemTime(new Date(2026, 10, 16, 12));
  try {
    await rewardXp(base, 10);
    const shared = await exportLibrary(base);
    await importLibrary(a, shared);
    await importLibrary(b, shared);
    await rewardXp(a, 10);
    await rewardXp(b, 15);

    const divergent = await exportLibrary(a);
    await importLibrary(b, divergent);
    await importLibrary(b, divergent);
    expect((await b.userStats.get(1))?.xp).toBe(35);
    const [day] = await b.activityLog.toArray();
    expect(day.xpGained).toBe(35);
    expect(Object.keys(day.xpAwards ?? {})).toHaveLength(3);
  } finally {
    vi.useRealTimers();
  }
});
afterEach(async () => {
  vi.restoreAllMocks();
  for (const db of databases) db.close();
  for (const db of databases.splice(0)) await db.delete();
});

it("clear progress removes every learning table and preserves settings", async () => {
  const db = fresh();
  const card = await seed(db);
  await recordReview(db, card, ReviewQuality.GOOD, false);
  await insertTranscript(db, "Hallo");
  await db.roleplayMessages.put({ position: 0, scenario: "Bakery", role: "user", content: "Hallo", timestamp: Date.now() });
  await db.settings.put({ key: "language", value: "de" });
  await clearAllProgress(db);
  for (const table of [db.vocabulary, db.transcripts, db.reviewEvents, db.userStats, db.activityLog, db.roleplayMessages]) {
    expect(await table.count(), table.name).toBe(0);
  }
  expect(await db.settings.count()).toBe(1);
});

it("rejects a review after deletion without resurrecting data or granting XP", async () => {
  const db = fresh(), card = await seed(db);
  await clearAllProgress(db);
  await expect(recordReview(db, card, ReviewQuality.GOOD, false)).rejects.toBeInstanceOf(StaleReviewError);
  expect(await db.vocabulary.count()).toBe(0);
  expect(await db.reviewEvents.count()).toBe(0);
  expect(await db.userStats.count()).toBe(0);
});

it("rejects a review when another tab edits the same card", async () => {
  const db = fresh(), card = await seed(db);
  await db.vocabulary.update(card.id!, { englishTranslation: "home" });
  await expect(recordReview(db, card, ReviewQuality.GOOD, false)).rejects.toBeInstanceOf(StaleReviewError);
  expect((await db.vocabulary.get(card.id!))?.englishTranslation).toBe("home");
  expect(await db.reviewEvents.count()).toBe(0);
});

it("only one of two concurrent tab reviews commits, even in the same millisecond", async () => {
  const db = fresh(), card = await seed(db), otherTab = fresh(db.name);
  vi.spyOn(Date, "now").mockReturnValue(card.lastModifiedAt);
  const results = await Promise.allSettled([
    recordReview(db, card, ReviewQuality.GOOD, false),
    recordReview(otherTab, card, ReviewQuality.GOOD, false),
  ]);
  expect(results.filter((result) => result.status === "fulfilled")).toHaveLength(1);
  expect(await db.reviewEvents.count()).toBe(1);
  expect((await db.userStats.get(1))?.xp).toBe(10);
});

it("measures actualDays since the latest review, including after metadata edits", async () => {
  const db = fresh(), card = await seed(db);
  const start = Date.now();
  const clock = vi.spyOn(Date, "now").mockReturnValue(start);
  await recordReview(db, card, ReviewQuality.AGAIN, false);
  expect((await db.reviewEvents.toArray())[0].actualDays).toBe(0);
  clock.mockReturnValue(start + 2 * 86_400_000);
  await saveVocabulary(db, { id: card.id, germanText: "Haus", englishTranslation: "home" });
  const current = (await db.vocabulary.toArray())[0];
  await recordReview(db, current, ReviewQuality.GOOD, false);
  expect((await db.reviewEvents.orderBy("id").last())?.actualDays).toBe(2);
});

it("hard is a correct answer and earns XP; again earns none", async () => {
  const db = fresh();
  const hardCard = await seed(db, "Haus");
  await recordReview(db, hardCard, ReviewQuality.HARD, false);
  expect((await db.userStats.get(1))?.xp).toBe(10);
  expect((await db.userStats.get(1))?.streak).toBe(1);

  await saveVocabulary(db, { germanText: "Baum", englishTranslation: "tree" });
  const againCard = (await db.vocabulary.toArray()).find((entry) => entry.germanText === "Baum")!;
  await recordReview(db, againCard, ReviewQuality.AGAIN, false);
  expect((await db.userStats.get(1))?.xp).toBe(10);
});

it("extra practice keeps its schedule, records history, and awards no XP", async () => {
  const db = fresh(), card = await seed(db);
  const scheduled = await recordReview(db, card, ReviewQuality.GOOD, false);
  const extra = await recordReview(db, scheduled, ReviewQuality.EASY, true);
  expect(extra.nextReview).toBe(scheduled.nextReview);
  expect(extra.reviewCount).toBe(scheduled.reviewCount);
  expect((await db.userStats.get(1))?.xp).toBe(10);
  expect(await db.reviewEvents.count()).toBe(2);
});

it("rolls back schedule and XP when the event cannot be saved", async () => {
  const db = fresh(), card = await seed(db);
  vi.spyOn(db.reviewEvents, "add").mockRejectedValueOnce(new Error("quota"));
  await expect(recordReview(db, card, ReviewQuality.GOOD, false)).rejects.toThrow("quota");
  expect(await db.vocabulary.get(card.id!)).toEqual(card);
  expect(await db.userStats.count()).toBe(0);
  expect(await db.activityLog.count()).toBe(0);
});

it("round-trips long phrases, analyzed transcripts, review links, and a conversation", async () => {
  const source = fresh(), target = fresh();
  const card = await seed(source, "Ich lerne Deutsch. ".repeat(12).trim());
  await recordReview(source, card, ReviewQuality.GOOD, false);
  const id = await insertTranscript(source, "Guten Morgen");
  await updateTranscriptAnalysis(source, id, "Good morning", '{"keywords":["Morgen"]}');
  const turn = { position: 0, scenario: "Bakery", role: "assistant" as const,
    content: "Guten Morgen", translation: "Good morning", timestamp: Date.now() };
  await source.roleplayMessages.add(turn);
  await seed(target, "Hund"); // Source and destination IDs deliberately differ.
  const backup = await exportLibrary(source);
  expect(backup.version).toBe(BACKUP_VERSION);
  await importLibrary(target, backup);
  await importLibrary(target, backup);
  const restored = await target.vocabulary.where("germanTextKey").equals(card.germanTextKey).first();
  expect(restored?.germanText).toBe(card.germanText);
  expect(restored?.id).not.toBe(card.id);
  expect(await target.reviewEvents.count()).toBe(1);
  expect((await target.reviewEvents.toArray())[0].vocabularyId).toBe(restored?.id);
  expect((await target.transcripts.toArray())[0]).toMatchObject({ translation: "Good morning", analysisJson: '{"keywords":["Morgen"]}' });
  expect(await target.roleplayMessages.toArray()).toEqual([turn]);
});

it("round-trips two senses with separate UUIDs, schedules, and review histories", async () => {
  const source = fresh(), target = fresh();
  await saveVocabulary(source, { germanText: "Bank", englishTranslation: "bench", article: "die" }, true);
  await saveVocabulary(source, { germanText: "Bank", englishTranslation: "financial institution", article: "die" }, true);
  const [bench, finance] = await source.vocabulary.orderBy(":id").toArray();
  await recordReview(source, bench, ReviewQuality.EASY, false);
  await recordReview(source, finance, ReviewQuality.AGAIN, false);
  await seed(target, "Hund");

  const backup = await exportLibrary(source);
  await importLibrary(target, backup);
  await importLibrary(target, backup);
  expect(await target.vocabulary.count()).toBe(3);
  const localBench = (await target.vocabulary.where("remoteId").equals(bench.remoteId).first())!;
  const localFinance = (await target.vocabulary.where("remoteId").equals(finance.remoteId).first())!;
  expect(localBench.englishTranslation).toBe("bench");
  expect(localFinance.englishTranslation).toBe("financial institution");
  expect(localBench.interval).toBeGreaterThan(localFinance.interval);
  const events = await target.reviewEvents.toArray();
  expect(events).toHaveLength(2);
  expect(events).toEqual(expect.arrayContaining([
    expect.objectContaining({ vocabularyId: localBench.id, rating: "EASY" }),
    expect.objectContaining({ vocabularyId: localFinance.id, rating: "AGAIN" }),
  ]));
});

it("keeps orphaned review history unlinked and does not overwrite a local conversation", async () => {
  const source = fresh(), target = fresh(), card = await seed(source);
  await recordReview(source, card, ReviewQuality.GOOD, false);
  await source.vocabulary.delete(card.id!);
  const local = { position: 0, scenario: "Hotel", role: "user" as const, content: "Hallo", timestamp: Date.now() };
  await target.roleplayMessages.add(local);
  await source.roleplayMessages.add({ ...local, scenario: "Bakery" });
  await seed(target, "Hund");
  await importLibrary(target, await exportLibrary(source));
  expect((await target.reviewEvents.toArray())[0].vocabularyId).toBeNull();
  expect(await target.roleplayMessages.toArray()).toEqual([local]);
});

it("undo restores transcript analysis and stable identity", async () => {
  const db = fresh();
  const id = await insertTranscript(db, "Hallo");
  await updateTranscriptAnalysis(db, id, "Hello", "{}");
  const original = (await db.transcripts.get(id))!;
  await deleteTranscript(db, original);
  await restoreTranscript(db, original);
  await restoreTranscript(db, original);
  const rows = await db.transcripts.toArray();
  expect(rows).toHaveLength(1);
  expect(rows[0]).toMatchObject({ remoteId: original.remoteId, translation: "Hello", analysisJson: "{}" });
});

it("refuses oversized exports before offering an unrestorable download", async () => {
  const db = fresh();
  await insertTranscript(db, "X".repeat(MAX_BACKUP_FILE_BYTES));
  await expect(exportLibrary(db)).rejects.toMatchObject({ reason: "capacity" });
  expect(await db.transcripts.count()).toBe(1);
});

it("rejects malformed new collections atomically and still accepts version 1", async () => {
  const source = fresh(), target = fresh();
  await seed(source);
  const backup = await exportLibrary(source);
  await expect(importLibrary(target, { ...backup, reviewEvents: [{ rating: "INVALID" }] })).rejects.toThrow();
  expect(await target.vocabulary.count()).toBe(0);
  await importLibrary(target, { ...backup, version: 1, reviewEvents: undefined, roleplayMessages: undefined });
  expect(await target.vocabulary.count()).toBe(1);
});

for (const renamed of [false, true]) {
  it(`a stale ${renamed ? "rename" : "content edit"} preserves a committed review`, async () => {
    const db = fresh(), snapshot = await seed(db);
    const reviewed = await recordReview(db, snapshot, ReviewQuality.GOOD, false);
    await saveVocabulary(db, { ...snapshot, germanText: renamed ? "Gebäude" : snapshot.germanText,
      englishTranslation: "a house" });
    const edited = await db.vocabulary.get(snapshot.id!);
    expect(edited).toMatchObject({ englishTranslation: "a house", reviewCount: reviewed.reviewCount,
      nextReview: reviewed.nextReview, interval: reviewed.interval, easeFactor: reviewed.easeFactor,
      remoteId: reviewed.remoteId, lastStudiedAt: reviewed.lastStudiedAt });
    expect(await db.reviewEvents.count()).toBe(1);
  });
}
