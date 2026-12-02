import { beforeEach, describe, expect, it, vi } from "vitest";
import { DeutschFlowDB, type VocabularyEntry } from "@/lib/db/schema";
import {
  findByGermanText,
  mergedWith,
  rewardXp,
  saveVocabulary,
  updateVocabulary,
  withFurthestScheduleOf,
} from "@/lib/db/repository";

let db: DeutschFlowDB;
let counter = 0;

beforeEach(() => {
  db = new DeutschFlowDB(`deutschflow-test-${Date.now()}-${counter++}`);
});

describe("saveVocabulary — VocabularyDao.save() port", () => {
  it("inserts a new word", async () => {
    await saveVocabulary(db, { germanText: "Hund", englishTranslation: "dog" });
    expect(await db.vocabulary.count()).toBe(1);
  });

  it("finds by german text NOCASE-style: 'hund' finds 'Hund'", async () => {
    await saveVocabulary(db, { germanText: "Hund", englishTranslation: "dog" });
    const found = await findByGermanText(db, "hund");
    expect(found?.germanText).toBe("Hund");
  });

  it("enriches a re-save of the same spelling, gloss, and article", async () => {
    await saveVocabulary(db, {
      germanText: "Übung",
      englishTranslation: "exercise",
      exampleSentence: "",
      article: "die",
    });

    // A later save fills in the plural.
    await saveVocabulary(db, {
      germanText: "Übung",
      englishTranslation: "exercise",
      article: "die",
      plural: "die Übungen",
    });

    expect(await db.vocabulary.count()).toBe(1);
    const row = (await db.vocabulary.toArray())[0];
    // Identity is not up for negotiation: the first spelling survives, the
    // newcomer's fields win where they are filled.
    expect(row.germanText).toBe("Übung");
    expect(row.article).toBe("die");
    expect(row.plural).toBe("die Übungen");
    expect(row.exampleSentence).toBe("");
  });

  it("keeps literal spelling variants independent under one lookup key", async () => {
    await saveVocabulary(db, { germanText: "Übung", englishTranslation: "exercise" });
    await saveVocabulary(db, { germanText: "Uebung", englishTranslation: "exercise" });
    expect(await db.vocabulary.where("germanTextKey").equals("uebung").count()).toBe(2);
  });

  it("takes the later timestamp so a touched word surfaces at the top", async () => {
    await saveVocabulary(db, {
      germanText: "Hund",
      englishTranslation: "dog",
      timestamp: 1_000,
    });
    await saveVocabulary(db, {
      germanText: "Hund",
      englishTranslation: "dog",
      timestamp: 2_000,
    });
    const row = (await db.vocabulary.toArray())[0];
    expect(row.timestamp).toBe(2_000);
  });

  it("edits the selected card when the new spelling already exists", async () => {
    await saveVocabulary(db, { germanText: "Hund", englishTranslation: "dog", article: "der" });
    await saveVocabulary(db, { germanText: "Katze", englishTranslation: "cat" });
    const hund = (await findByGermanText(db, "Hund"))!;
    const katze = (await findByGermanText(db, "Katze"))!;

    await saveVocabulary(db, { ...katze, germanText: "Hund" });

    expect(await db.vocabulary.count()).toBe(2);
    expect(await db.vocabulary.get(hund.id!)).toEqual(hund);
    expect(await db.vocabulary.get(katze.id!)).toMatchObject({
      germanText: "Hund", englishTranslation: "cat", remoteId: katze.remoteId,
    });
  });

  it("advances lastModifiedAt on a content edit", async () => {
    await saveVocabulary(db, { germanText: "Buch", englishTranslation: "book" });
    const first = (await findByGermanText(db, "Buch"))!;
    await saveVocabulary(db, { ...first, englishTranslation: "tome", lastModifiedAt: first.lastModifiedAt + 1 });
    const edited = (await db.vocabulary.get(first.id!))!;
    expect(edited.lastModifiedAt).toBeGreaterThan(first.lastModifiedAt);
    expect(edited.englishTranslation).toBe("tome");
  });

  it("updateVocabulary advances lastModifiedAt", async () => {
    await saveVocabulary(db, { germanText: "Tisch", englishTranslation: "table" });
    const row = (await findByGermanText(db, "Tisch"))!;
    const oldMod = row.lastModifiedAt;

    await new Promise((r) => setTimeout(r, 5));
    await updateVocabulary(db, { ...row, englishTranslation: "desk" });
    const updated = (await findByGermanText(db, "Tisch"))!;
    expect(updated.lastModifiedAt).toBeGreaterThan(oldMod);
    expect(updated.englishTranslation).toBe("desk");
  });

  /**
   * The library's edit sheet writes the row back through saveVocabulary, which
   * builds a fresh record from a fixed list of fields. Every field missing from
   * that list was deleted by an edit: renaming a word also erased when it was
   * last studied, which is the value the merge rules use to decide which of two
   * copies of a card keeps its progress.
   */
  it("keeps a studied card's lastStudiedAt when the user edits it", async () => {
    await saveVocabulary(db, { germanText: "Haus", englishTranslation: "house" });
    const row = (await findByGermanText(db, "Haus"))!;
    const studiedAt = 1_700_000_000_000;
    // What recordReview writes when the card is answered Good.
    await db.vocabulary.update(row.id!, {
      reviewCount: 4,
      interval: 9,
      nextReview: studiedAt + 9 * 86_400_000,
      lastStudiedAt: studiedAt,
    });

    const beforeEdit = (await findByGermanText(db, "Haus"))!;
    await saveVocabulary(db, { ...beforeEdit, englishTranslation: "the house" });

    const edited = (await db.vocabulary.get(row.id!))!;
    expect(edited.englishTranslation).toBe("the house");
    expect(edited.lastStudiedAt).toBe(studiedAt);
    // The schedule travels with the same identity, as it did before.
    expect(edited.reviewCount).toBe(4);
    expect(edited.interval).toBe(9);
  });

  it("rejects a stale edit after the card is deleted", async () => {
    await saveVocabulary(db, { germanText: "Weg", englishTranslation: "way" });
    const row = (await findByGermanText(db, "Weg"))!;
    await db.vocabulary.delete(row.id!);

    await expect(saveVocabulary(db, { ...row, englishTranslation: "the way" })).rejects.toThrow("no longer exists");
    expect(await db.vocabulary.count()).toBe(0);
  });

  it("preserves both review histories when a rename gives two cards the same spelling", async () => {
    // Card 1: Katze (id 1), reviewed 5 times
    await saveVocabulary(db, { germanText: "Katze", englishTranslation: "cat" });
    const katze = (await findByGermanText(db, "Katze"))!;
    for (let i = 0; i < 5; i++) {
      await db.reviewEvents.add({
        vocabularyId: katze.id!,
        rating: "GOOD",
        scheduledDays: i * 2,
        actualDays: i * 2,
        reviewedAtTimestamp: 1000 + i * 100,
        isExtraPractice: false,
        remoteId: `review-katze-${i}`,
      });
    }

    // Card 2: Hund (id 2), reviewed 2 times
    await saveVocabulary(db, { germanText: "Hund", englishTranslation: "dog" });
    const hund = (await findByGermanText(db, "Hund"))!;
    for (let i = 0; i < 2; i++) {
      await db.reviewEvents.add({
        vocabularyId: hund.id!,
        rating: "EASY",
        scheduledDays: i * 3,
        actualDays: i * 3,
        reviewedAtTimestamp: 2000 + i * 100,
        isExtraPractice: false,
        remoteId: `review-hund-${i}`,
      });
    }

    // Update Katze's schedule to 5 reviews, interval 15
    await db.vocabulary.update(katze.id!, {
      reviewCount: 5,
      interval: 15,
      nextReview: 50_000,
      easeFactor: 2.6,
    });

    // Rename Katze -> Hund (collision with Hund)
    await saveVocabulary(db, {
      id: katze.id,
      germanText: "Hund",
      englishTranslation: "feline & canine",
    });

    expect(await db.vocabulary.count()).toBe(2);
    expect(await db.vocabulary.get(hund.id!)).toEqual(hund);
    expect(await db.vocabulary.get(katze.id!)).toMatchObject({
      germanText: "Hund", reviewCount: 5, interval: 15, easeFactor: 2.6,
    });
    expect(await db.reviewEvents.where("vocabularyId").equals(katze.id!).count()).toBe(5);
    expect(await db.reviewEvents.where("vocabularyId").equals(hund.id!).count()).toBe(2);
  });

  it("leaves existing events in place when a card is renamed", async () => {
    await saveVocabulary(db, { germanText: "Baum", englishTranslation: "tree" });
    const baum = (await findByGermanText(db, "Baum"))!;
    await saveVocabulary(db, { germanText: "Wald", englishTranslation: "forest" });
    const wald = (await findByGermanText(db, "Wald"))!;

    // Both cards have a review event with the same remoteId (e.g. from prior cross-sync)
    await db.reviewEvents.add({
      vocabularyId: baum.id!,
      rating: "GOOD",
      scheduledDays: 1,
      actualDays: 1,
      reviewedAtTimestamp: 1000,
      isExtraPractice: false,
      remoteId: "shared-remote-event-1",
    });
    await db.reviewEvents.add({
      vocabularyId: wald.id!,
      rating: "GOOD",
      scheduledDays: 1,
      actualDays: 1,
      reviewedAtTimestamp: 1000,
      isExtraPractice: false,
      remoteId: "shared-remote-event-1",
    });

    // Rename Wald -> Baum
    await saveVocabulary(db, {
      id: wald.id,
      germanText: "Baum",
      englishTranslation: "woods",
    });

    const events = await db.reviewEvents.toArray();
    expect(events.map((event) => event.vocabularyId)).toEqual([baum.id, wald.id]);
  });

  it("keeps both new schedules when an unreviewed card is renamed", async () => {
    await saveVocabulary(db, { germanText: "Apfel", englishTranslation: "apple" });
    const apfel = (await findByGermanText(db, "Apfel"))!;
    await saveVocabulary(db, { germanText: "Birne", englishTranslation: "pear" });
    const birne = (await findByGermanText(db, "Birne"))!;

    await saveVocabulary(db, {
      id: birne.id,
      germanText: "Apfel",
      englishTranslation: "fruit",
    });

    expect(await db.vocabulary.count()).toBe(2);
    for (const id of [apfel.id!, birne.id!]) {
      expect(await db.vocabulary.get(id)).toMatchObject({ reviewCount: 0, interval: 0, easeFactor: 2.5 });
    }
  });

  it("preserves twenty historical review events on rename", async () => {
    await saveVocabulary(db, { germanText: "Sonne", englishTranslation: "sun" });
    const sonne = (await findByGermanText(db, "Sonne"))!;
    await saveVocabulary(db, { germanText: "Mond", englishTranslation: "moon" });
    const mond = (await findByGermanText(db, "Mond"))!;

    for (let i = 0; i < 20; i++) {
      await db.reviewEvents.add({
        vocabularyId: mond.id!,
        rating: "GOOD",
        scheduledDays: i,
        actualDays: i,
        reviewedAtTimestamp: 1000 + i * 10,
        isExtraPractice: false,
        remoteId: `mond-event-${i}`,
      });
    }

    await saveVocabulary(db, {
      id: mond.id,
      germanText: "Sonne",
      englishTranslation: "celestial body",
    });

    const events = await db.reviewEvents.toArray();
    expect(events).toHaveLength(20);
    expect(await db.vocabulary.get(sonne.id!)).toEqual(sonne);
    for (const e of events) {
      expect(e.vocabularyId).toBe(mond.id);
    }
  });

  it("keeps Maße and Masse as distinct vocabulary entries", async () => {
    await saveVocabulary(db, { germanText: "Maße", englishTranslation: "dimensions" });
    await saveVocabulary(db, { germanText: "Masse", englishTranslation: "mass" });

    expect(await db.vocabulary.count()).toBe(2);
    const masse = await findByGermanText(db, "Masse");
    const masseEszett = await findByGermanText(db, "Maße");
    expect(masse).toBeDefined();
    expect(masseEszett).toBeDefined();
    expect(masse?.id).not.toBe(masseEszett?.id);
  });

  it("rolls back a rename when the write fails", async () => {
    await saveVocabulary(db, { germanText: "Wasser", englishTranslation: "water" });
    const wasser = (await findByGermanText(db, "Wasser"))!;
    await saveVocabulary(db, { germanText: "Feuer", englishTranslation: "fire" });
    const feuer = (await findByGermanText(db, "Feuer"))!;

    await db.reviewEvents.add({
      vocabularyId: feuer.id!,
      rating: "GOOD",
      scheduledDays: 1,
      actualDays: 1,
      reviewedAtTimestamp: 1000,
      isExtraPractice: false,
      remoteId: "feuer-event-1",
    });

    const putSpy = vi.spyOn(db.vocabulary, "put").mockRejectedValueOnce(new Error("Disk write failed"));

    await expect(
      saveVocabulary(db, {
        id: feuer.id,
        germanText: "Wasser",
        englishTranslation: "element",
      })
    ).rejects.toThrow("Disk write failed");

    putSpy.mockRestore();

    // Verify atomic rollback: both cards still exist and review event still points to feuer!
    expect(await db.vocabulary.count()).toBe(2);
    const feuerAfter = await findByGermanText(db, "Feuer");
    const wasserAfter = await findByGermanText(db, "Wasser");
    expect(feuerAfter).toBeDefined();
    expect(wasserAfter).toBeDefined();
    expect(wasserAfter?.id).toBe(wasser.id);

    const events = await db.reviewEvents.toArray();
    expect(events).toHaveLength(1);
    expect(events[0].vocabularyId).toBe(feuer.id);
  });
});

describe("mergedWith pure function", () => {
  it("advances lastModifiedAt to max of existing, incoming, and now", () => {
    const existing = {
      id: 1,
      germanText: "Hund",
      germanTextKey: "hund",
      englishTranslation: "dog",
      timestamp: 1000,
      exampleSentence: "",
      article: "",
      plural: "",
      conjugation: "",
      synonyms: "",
      antonyms: "",
      nextReview: 0,
      interval: 0,
      easeFactor: 2.5,
      reviewCount: 0,
      remoteId: "uuid-1",
      lastModifiedAt: 1000,
    };

    const merged = mergedWith(existing, { germanText: "Hund", englishTranslation: "hound", lastModifiedAt: 2000 }, 3000);
    expect(merged.lastModifiedAt).toBe(3000);
    expect(merged.englishTranslation).toBe("hound");

    const futureMerged = mergedWith(existing, { germanText: "Hund", englishTranslation: "hound", lastModifiedAt: 5000 }, 3000);
    expect(futureMerged.lastModifiedAt).toBe(5000);
  });
});

describe("rewardXp — the atomic read-modify-write", () => {
  it("banks XP and starts the streak on the first award", async () => {
    const stats = await rewardXp(db);
    expect(stats.xp).toBe(10);
    expect(stats.streak).toBe(1);
    expect(await db.userStats.count()).toBe(1);
  });

  it("keeps one row across awards", async () => {
    await rewardXp(db);
    await rewardXp(db, 5);
    const stats = await rewardXp(db);
    expect(stats.xp).toBe(25);
    expect(await db.userStats.count()).toBe(1);
  });
});

describe("withFurthestScheduleOf — pedagogical SRS merge policy", () => {
  const baseEntry: VocabularyEntry = {
    id: 1,
    germanText: "Hund",
    germanTextKey: "hund",
    englishTranslation: "dog",
    timestamp: 1000,
    exampleSentence: "Der Hund bellt.",
    article: "der",
    plural: "Hunde",
    conjugation: "",
    synonyms: "",
    antonyms: "",
    remoteId: "00000000-0000-4000-8000-000000000001",
    nextReview: 0,
    interval: 0,
    easeFactor: 2.5,
    reviewCount: 0,
    lastModifiedAt: 1000,
  };

  it("preserves a recent lapse over an older mastered schedule", () => {
    // Survivor had a mature schedule from 3 days ago (T1 = 1000)
    const matureSurvivor = {
      ...baseEntry,
      reviewCount: 5,
      interval: 30,
      nextReview: 200_000,
      easeFactor: 2.6,
      lastModifiedAt: 1000,
      lastStudiedAt: 1000,
    };
    // Learner failed the card today (T2 = 5000, quality AGAIN -> interval 0, nextReview 0, ease penalty)
    const recentLapse = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.4,
      lastModifiedAt: 5000,
      lastStudiedAt: 5000,
    };

    const merged = withFurthestScheduleOf(matureSurvivor, recentLapse, 5000);
    // The lapse MUST win: the learner forgot the word and must review it now!
    expect(merged.reviewCount).toBe(0);
    expect(merged.interval).toBe(0);
    expect(merged.nextReview).toBe(0);
    expect(merged.easeFactor).toBe(2.4);
  });

  it("preserves a recent remastering over an older lapse", () => {
    // Survivor was a lapsed card from yesterday (T1 = 1000)
    const lapsedSurvivor = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.3,
      lastModifiedAt: 1000,
      lastStudiedAt: 1000,
    };
    // Learner restudied and mastered the card today (T2 = 5000)
    const remastered = {
      ...baseEntry,
      reviewCount: 4,
      interval: 15,
      nextReview: 300_000,
      easeFactor: 2.5,
      lastModifiedAt: 5000,
      lastStudiedAt: 5000,
    };

    const merged = withFurthestScheduleOf(lapsedSurvivor, remastered, 5000);
    expect(merged.reviewCount).toBe(4);
    expect(merged.interval).toBe(15);
    expect(merged.nextReview).toBe(300_000);
    expect(merged.easeFactor).toBe(2.5);
  });

  it("preserves recent lapse even when content was edited after the lapse", () => {
    // Survivor was mastered at T=1000, but edited for typos at T=9000
    const matureSurvivorEdited = {
      ...baseEntry,
      reviewCount: 5,
      interval: 30,
      nextReview: 200_000,
      easeFactor: 2.6,
      lastModifiedAt: 9000,
      lastStudiedAt: 1000,
    };
    // Card lapsed at T=2000
    const recentLapse = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.4,
      lastModifiedAt: 2000,
      lastStudiedAt: 2000,
    };

    // Study timestamps (1000 vs 2000) determine that recentLapse is the newer learning event,
    // ignoring lastModifiedAt (9000) from typographical edits.
    const merged = withFurthestScheduleOf(matureSurvivorEdited, recentLapse, 5000);
    expect(merged.reviewCount).toBe(0);
    expect(merged.interval).toBe(0);
    expect(merged.nextReview).toBe(0);
    expect(merged.easeFactor).toBe(2.4);
  });

  it("favors due/lapsed card when timestamps are tied to avoid burying review", () => {
    const futureCard = {
      ...baseEntry,
      reviewCount: 3,
      interval: 20,
      nextReview: 150_000,
      easeFactor: 2.5,
      lastModifiedAt: 2000,
    };
    const dueCard = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.3,
      lastModifiedAt: 2000,
    };

    const merged = withFurthestScheduleOf(futureCard, dueCard, 50_000);
    expect(merged.interval).toBe(0);
    expect(merged.nextReview).toBe(0);
    expect(merged.easeFactor).toBe(2.3);
  });

  it("favors sooner review when both future schedules have tied timestamps", () => {
    const furtherCard = {
      ...baseEntry,
      reviewCount: 4,
      interval: 25,
      nextReview: 250_000,
      easeFactor: 2.6,
      lastModifiedAt: 1000,
    };
    const soonerCard = {
      ...baseEntry,
      reviewCount: 3,
      interval: 10,
      nextReview: 100_000,
      easeFactor: 2.5,
      lastModifiedAt: 1000,
    };

    const merged = withFurthestScheduleOf(furtherCard, soonerCard, 50_000);
    expect(merged.nextReview).toBe(100_000);
    expect(merged.interval).toBe(10);
  });

  it("ensures unreviewed content edits never wipe out existing study progress", () => {
    const studiedSurvivor = {
      ...baseEntry,
      reviewCount: 5,
      interval: 30,
      nextReview: 200_000,
      easeFactor: 2.6,
      lastModifiedAt: 1000,
    };
    const unreviewedEdit = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.5,
      lastModifiedAt: 9000, // freshly edited timestamp
    };

    const merged = withFurthestScheduleOf(studiedSurvivor, unreviewedEdit, 9000);
    expect(merged.reviewCount).toBe(5);
    expect(merged.interval).toBe(30);
    expect(merged.nextReview).toBe(200_000);
  });

  it("preserves a recent lapse when incoming card had a content edit after the lapse", () => {
    // Survivor had a lapse at T=5000
    const lapsedSurvivor = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.4,
      lastModifiedAt: 5000,
      lastStudiedAt: 5000,
    };
    // Other was mastered earlier at T=1000, but content (typo) was edited at T=9000
    const editedMastered = {
      ...baseEntry,
      reviewCount: 5,
      interval: 30,
      nextReview: 200_000,
      easeFactor: 2.6,
      lastModifiedAt: 9000, // Typo fixed at 9000
      lastStudiedAt: 1000,  // But last studied at 1000
    };

    const merged = withFurthestScheduleOf(lapsedSurvivor, editedMastered, 9000);
    // The lapse at 5000 is more recent than study at 1000; content edit at 9000 must NOT erase it
    expect(merged.reviewCount).toBe(0);
    expect(merged.interval).toBe(0);
    expect(merged.nextReview).toBe(0);
    expect(merged.easeFactor).toBe(2.4);
  });

  it("preserves a recent lapse even without study timestamps when content was edited later", () => {
    const lapsedSurvivor = {
      ...baseEntry,
      reviewCount: 0,
      interval: 0,
      nextReview: 0,
      easeFactor: 2.4,
      lastModifiedAt: 5000,
    };
    const editedMastered = {
      ...baseEntry,
      reviewCount: 5,
      interval: 30,
      nextReview: 200_000,
      easeFactor: 2.6,
      lastModifiedAt: 9000,
    };

    const merged = withFurthestScheduleOf(lapsedSurvivor, editedMastered, 9000);
    expect(merged.reviewCount).toBe(0);
    expect(merged.interval).toBe(0);
    expect(merged.nextReview).toBe(0);
  });
});
