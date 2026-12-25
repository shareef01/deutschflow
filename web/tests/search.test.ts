import { describe, expect, it } from "vitest";
import { matchesGerman, matchesPlain, prepareGermanQuery } from "@/lib/search";

// R-07 (AUDIT_2026-10-22): "madchen" didn't find "Mädchen".
function finds(text: string, query: string): boolean {
  const q = prepareGermanQuery(query);
  if (!q) throw new Error("blank query");
  return matchesGerman(text, q);
}

describe("German search matching", () => {
  it("finds a word from each way people type it", () => {
    for (const query of ["Mädchen", "mädchen", "maedchen", "madchen", "MADCHEN"]) {
      expect(finds("das Mädchen", query), query).toBe(true);
    }
  });

  it("finds ß from ss, and the reverse", () => {
    expect(finds("die Straße", "strasse")).toBe(true);
    expect(finds("die Strasse", "straße")).toBe(true);
  });

  it("matches substrings, not just whole words", () => {
    expect(finds("Ich möchte einen Kaffee", "mochte ein")).toBe(true);
  });

  it("does not match unrelated text", () => {
    expect(finds("der Hund", "katze")).toBe(false);
    expect(finds("die Tür", "tor")).toBe(false);
  });

  it("lets an umlaut and its plain vowel meet, which is fine for a search box", () => {
    // "schon" and "schön" are different words, but someone typing either
    // without umlauts wants to see both.
    expect(finds("schon", "schön")).toBe(true);
  });

  // DF-Q-001: ported from Android's GermanSearchTest, so both apps find the same words.
  it("finds loanwords typed without their accents", () => {
    expect(finds("das Café", "cafe")).toBe(true);
    expect(finds("naïve Frage", "naive")).toBe(true);
    expect(finds("mein Résumé", "resume")).toBe(true);
    expect(finds("el niño", "nino")).toBe(true);
    expect(finds("français", "francais")).toBe(true);
  });

  it("finds loanwords typed with their accents too", () => {
    expect(finds("das Café", "café")).toBe(true);
    expect(finds("das Café", "CAFÉ")).toBe(true);
    expect(finds("das Cafe", "café")).toBe(true);
    expect(finds("naïve Frage", "naïve")).toBe(true);
  });

  it("folds accents on decomposed input as well", () => {
    // "e" + U+0301 (combining acute) is how some keyboards and imports spell é.
    expect(finds("das Cafe\u0301", "cafe")).toBe(true);
    expect(finds("das Café", "cafe\u0301")).toBe(true);
    // Marks inside the word: a plain substring match can't find these by luck.
    expect(finds("mein Re\u0301sume\u0301", "resume")).toBe(true);
    expect(finds("nai\u0308ve Frage", "naive")).toBe(true);
  });

  it("keeps the German rules intact while folding accents", () => {
    expect(finds("das Mädchen", "madchen")).toBe(true);
    expect(finds("das Mädchen", "maedchen")).toBe(true);
    expect(finds("die Straße", "strasse")).toBe(true);
    expect(finds("die Strasse", "straße")).toBe(true);
    expect(finds("Käse und Café", "kase")).toBe(true);
    expect(finds("don't", "dont")).toBe(true);
    expect(finds("don’t", "dont")).toBe(true);
  });

  it("does not match unrelated words because of accent folding", () => {
    expect(finds("das Café", "cafeteria")).toBe(false);
    expect(finds("naïve", "naive2")).toBe(false);
    expect(finds("die Tür", "tor")).toBe(false);
  });

  it("treats a blank query as no filter", () => {
    expect(prepareGermanQuery("   ")).toBeNull();
  });

  it("matches the English side case-insensitively and tolerates a missing field", () => {
    const q = prepareGermanQuery("Apple")!;
    expect(matchesPlain("the apple", q)).toBe(true);
    expect(matchesPlain(undefined, q)).toBe(false);
  });
});
