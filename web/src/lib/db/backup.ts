import type {
  DeutschFlowDB,
  VocabularyEntry,
  TranscriptEntry,
  ActivityEntry,
  RoleplayMessageEntry,
  ReviewEventEntry,
} from "./schema";
import { foldGermanKey, sameVocabularySense, UUID_REGEX } from "./schema";
import { withFurthestScheduleOf } from "./repository";

/**
 * Export and import for the whole library.
 *
 * This exists because IndexedDB is the ONLY copy of everything the user has built
 * — vocabulary, transcripts, XP, streak, the activity heatmap — and the browser is
 * entitled to throw it away. Safari evicts non-installed PWAs after seven days of
 * non-use; Chrome evicts under storage pressure; clearing site data takes it; a new
 * browser or device starts empty. The Android app keeps its data in Room on the
 * device's own filesystem (excluded from OS backup and device transfer) and has its
 * own manual export/import in Settings that reads and writes this same archive
 * format (see docs/BACKUP_FORMAT.md).
 *
 * Settings, deliberately, are NOT exported. The only interesting one is the API key
 * ciphertext, and it is undecryptable anywhere but the browser that wrote it — the
 * vault key is non-extractable and stays in its own IndexedDB. Carrying bytes
 * nothing can read into a backup file is worse than leaving them out: it looks like
 * the key travelled when it did not.
 */

/** Use v4 for ordinary exports so older clients can still restore them. */
export const BACKUP_VERSION = 4;
const LEGACY_XP_BACKUP_VERSION = 5;
const MAX_PORTABLE_XP = 2_147_483_647;

export const ENCRYPTED_BACKUP_FORMAT = "deutschflow-library-encrypted";
export const ENCRYPTED_BACKUP_VERSION = 1;
export const KDF_ALGORITHM = "PBKDF2WithHmacSHA256";
export const ITERATIONS = 210_000;
export const MIN_ITERATIONS = 50_000;
export const MAX_ITERATIONS = 1_000_000;
export const SALT_LENGTH_BYTES = 16;
export const MIN_SALT_BYTES = 16;
export const MAX_SALT_BYTES = 64;
export const IV_LENGTH_BYTES = 12;
export const TAG_LENGTH_BITS = 128;

export const MAX_PLAINTEXT_BACKUP_BYTES = 50 * 1024 * 1024; // 50 MiB
export const MAX_BACKUP_FILE_BYTES = MAX_PLAINTEXT_BACKUP_BYTES;
export const MAX_CIPHERTEXT_BYTES = MAX_PLAINTEXT_BACKUP_BYTES + 16;
export const MAX_BASE64_CIPHERTEXT_LENGTH = Math.floor((MAX_CIPHERTEXT_BYTES + 2) / 3) * 4;
export const MAX_ENCRYPTED_BACKUP_FILE_BYTES = 70 * 1024 * 1024; // 70 MiB

export const MAX_TEXT_FIELD_LENGTH = 200_000;
export const MAX_SHORT_TEXT_FIELD_LENGTH = 10_000;

export interface EncryptedBackupEnvelope {
  format: "deutschflow-library-encrypted";
  version: number;
  kdf: "PBKDF2WithHmacSHA256";
  iterations: number;
  salt: string;
  iv: string;
  ciphertext: string;
}

export interface LibraryBackup {
  format: "deutschflow-library";
  version: number;
  exportedAt: string;
  vocabulary: unknown[];
  transcripts: unknown[];
  userStats: unknown[];
  activityLog: unknown[];
  reviewEvents?: unknown[];
  roleplayMessages?: unknown[];
}

export async function exportLibrary(db: DeutschFlowDB): Promise<LibraryBackup> {
  return db.transaction("r", [db.vocabulary, db.transcripts, db.userStats, db.activityLog,
    db.reviewEvents, db.roleplayMessages], async () => {
    const [vocabulary, transcripts, userStats, activityLog, reviewEvents, roleplayMessages] = await Promise.all([
      db.vocabulary.toArray(),
      db.transcripts.toArray(),
      db.userStats.toArray(),
      db.activityLog.toArray(),
      db.reviewEvents.toArray(),
      db.roleplayMessages.orderBy("position").toArray(),
    ]);

    const hasLegacyXp = userStats.some((row) => row.xp > MAX_LIFETIME_XP)
      || activityLog.some((row) => row.xpGained > MAX_DAILY_XP);
    const backup: LibraryBackup = {
      format: "deutschflow-library",
      version: hasLegacyXp ? LEGACY_XP_BACKUP_VERSION : BACKUP_VERSION,
      exportedAt: new Date().toISOString(),
      vocabulary: vocabulary.map((row) =>
        row.lastStudiedAt === undefined || validStudyTimestamp(row.lastStudiedAt)
          ? row
          : { ...row, lastStudiedAt: undefined }),
      transcripts,
      userStats,
      activityLog,
      reviewEvents,
      roleplayMessages,
    };
    // Never offer a successful download that this application cannot restore.
    validateBackup(backup);
    return backup;
  });
}

export async function exportEncryptedLibrary(db: DeutschFlowDB, passphrase: string): Promise<string> {
  const backup = await exportLibrary(db);
  const plainJson = JSON.stringify(backup, null, 2);
  return encryptBackup(plainJson, passphrase);
}

export interface ImportResult {
  vocabularyAdded: number;
  vocabularyMerged: number;
  transcriptsAdded: number;
  reviewEventsAdded?: number;
  roleplayMessagesAdded?: number;
  roleplayMessagesSkipped?: number;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function str(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

function realArticle(value: unknown): string {
  const a = typeof value === "string" ? value : "";
  return a === "none" ? "" : a;
}

function num(value: unknown, fallback: number): number {
  return typeof value === "number" && Number.isFinite(value) ? value : fallback;
}

/**
 * Merges a backup into the current library.
 *
 * Additive, never destructive: importing into a library that already has words
 * folds them together rather than replacing, so restoring an old backup onto a
 * newer device cannot lose the words added since. Vocabulary goes through
 * [saveVocabulary], which is the one path that resolves a `germanTextKey`
 * collision — so an imported duplicate merges under exactly the rule the app
 * applies when the same word is saved twice.
 *
 * A row's SRS schedule rides along with it only when the word is new here; an
 * existing row keeps its own, because the schedule on this device reflects reviews
 * this device actually saw.
 */

// The schema has exactly one aggregate stats row (id = 1). Accepting extras would
// make the selected row depend on input ordering while silently discarding data.
export const MAX_USER_STATS_ROWS = 1;

// Limit the whole payload, not individual legitimate phrases or years of history.
export const MAX_REMOTE_ID_LENGTH = 100;

const MAX_FUTURE_TIMESTAMP = 4_102_444_800_000; // 2100-01-01T00:00:00Z
const MAX_STUDY_CLOCK_SKEW_MS = 86_400_000;

function validStudyTimestamp(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value)
    && value >= 0 && value <= Math.min(MAX_FUTURE_TIMESTAMP, Date.now() + MAX_STUDY_CLOCK_SKEW_MS);
}

function normalizeBackupEase(value: number): number {
  return value === Math.fround(1.3) ? 1.3 : value;
}

const XP_AWARD_ID = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/;
export const MAX_DAILY_XP = 100_000;
export const MAX_LIFETIME_XP = 10_000_000;

function awardTotal(awards: Record<string, number> | undefined): number {
  return Object.values(awards ?? {}).reduce((sum, amount) => sum + amount, 0);
}

function mergeActivity(existing: ActivityEntry, incoming: ActivityEntry): ActivityEntry {
  const xpAwards = { ...existing.xpAwards };
  for (const [id, amount] of Object.entries(incoming.xpAwards ?? {})) {
    if (xpAwards[id] !== undefined && xpAwards[id] !== amount) {
      throw new ImportError("invalid", "Conflicting XP award amounts.");
    }
    xpAwards[id] = amount;
  }
  const legacyXp = Math.max(
    existing.xpGained - awardTotal(existing.xpAwards),
    incoming.xpGained - awardTotal(incoming.xpAwards),
  );
  const xpGained = legacyXp + awardTotal(xpAwards);
  const dailyLimit = Math.max(existing.xpGained, incoming.xpGained) > MAX_DAILY_XP ? MAX_PORTABLE_XP : MAX_DAILY_XP;
  if (xpGained > dailyLimit) {
    throw new ImportError("invalid", "Merged daily XP exceeds the backup limit.");
  }
  return {
    date: existing.date, xpGained,
    timestamp: xpGained === existing.xpGained && existing.xpGained > incoming.xpGained
      ? existing.timestamp
      : xpGained === incoming.xpGained && incoming.xpGained > existing.xpGained
        ? incoming.timestamp
        : Math.max(existing.timestamp, incoming.timestamp),
    ...(Object.keys(xpAwards).length ? { xpAwards } : {}),
  };
}

export function isValidCalendarDate(dateStr: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr)) return false;
  const [yStr, mStr, dStr] = dateStr.split("-");
  const year = Number.parseInt(yStr, 10);
  const month = Number.parseInt(mStr, 10);
  const day = Number.parseInt(dStr, 10);
  if (year < 2000 || year > 2100) return false;
  if (month < 1 || month > 12) return false;
  if (day < 1 || day > 31) return false;
  const d = new Date(Date.UTC(year, month - 1, day));
  return (
    d.getUTCFullYear() === year &&
    d.getUTCMonth() === month - 1 &&
    d.getUTCDate() === day
  );
}

export function deterministicTranscriptId(fullText: string, timestamp: number): string {
  const normalizedText = fullText.trim().replace(/\r\n/g, "\n");
  const canonicalTime = Math.floor(timestamp);
  const input = `${canonicalTime}:${normalizedText}`;

  // 128-bit multi-state hash with Murmur3 avalanche mixing
  let h1 = 0x6a09e667;
  let h2 = 0xbb67ae85;
  let h3 = 0x3c6ef372;
  let h4 = 0xa54ff53a;

  for (let i = 0; i < input.length; i++) {
    const code = input.charCodeAt(i);
    h1 = Math.imul(h1 ^ code, 0xcc9e2d51);
    h1 = (h1 << 13) | (h1 >>> 19);
    h1 = Math.imul(h1, 5) + 0xe6546b64;

    h2 = Math.imul(h2 ^ (code + i), 0x1b873593);
    h2 = (h2 << 15) | (h2 >>> 17);
    h2 = Math.imul(h2, 5) + 0x85ebca6b;

    h3 = Math.imul(h3 ^ ((code << 8) | (code >>> 8)), 0x85ebca6b);
    h3 = (h3 << 17) | (h3 >>> 15);
    h3 = Math.imul(h3, 5) + 0xc2b2ae35;

    h4 = Math.imul(h4 ^ (code * 31), 0xc2b2ae35);
    h4 = (h4 << 19) | (h4 >>> 13);
    h4 = Math.imul(h4, 5) + 0x7f4a7c15;
  }

  const avalanche = (h: number) => {
    h ^= h >>> 16;
    h = Math.imul(h, 0x85ebca6b);
    h ^= h >>> 13;
    h = Math.imul(h, 0xc2b2ae35);
    h ^= h >>> 16;
    return h >>> 0;
  };

  const a1 = avalanche(h1);
  const a2 = avalanche(h2);
  const a3 = avalanche(h3);
  const a4 = avalanche(h4);

  const hex1 = a1.toString(16).padStart(8, "0");
  const hex2 = (a2 >>> 16).toString(16).padStart(4, "0");
  const hex3 = ("5" + ((a2 >>> 4) & 0x0fff).toString(16).padStart(3, "0"));
  const hex4 = (((a3 >>> 24) & 0x3f) | 0x80).toString(16).padStart(2, "0") + ((a3 >>> 16) & 0xff).toString(16).padStart(2, "0");
  const hex5 = ((a3 & 0xffff).toString(16).padStart(4, "0") + a4.toString(16).padStart(8, "0"));

  return `${hex1}-${hex2}-${hex3}-${hex4}-${hex5}`.toLowerCase();
}

export function sanitizeRemoteId(value: unknown, fullText = "", timestamp = 0): string {
  const s = str(value).trim();
  if (UUID_REGEX.test(s)) {
    return s.toLowerCase();
  }
  if (fullText) {
    return deterministicTranscriptId(fullText, timestamp);
  }
  return crypto.randomUUID();
}

export function parseDateToOrdinal(dateStr: string): number {
  const [y, m, d] = dateStr.split("-").map((n) => Number.parseInt(n, 10));
  return Math.floor(Date.UTC(y, m - 1, d) / 86_400_000);
}

export function calculateStreakFromDates(dates: string[], today = new Date()): number {
  const todayOrdinal = Math.floor(
    Date.UTC(today.getFullYear(), today.getMonth(), today.getDate()) / 86_400_000
  );
  const yesterdayOrdinal = todayOrdinal - 1;
  // Tolerate +1 day timezone shift (e.g., backup exported east of UTC), matching Android.
  // Ignore dates strictly beyond tomorrow so stray future entries cannot break a live streak.
  const tomorrowOrdinal = todayOrdinal + 1;

  const ordinals = Array.from(
    new Set(
      dates
        .filter(isValidCalendarDate)
        .map(parseDateToOrdinal)
        .filter((ord) => ord <= tomorrowOrdinal)
    )
  ).sort((a, b) => b - a);

  if (ordinals.length === 0) return 0;

  const latest = ordinals[0];
  if (latest !== todayOrdinal && latest !== yesterdayOrdinal && latest !== tomorrowOrdinal) {
    return 0;
  }

  let streak = 0;
  let expected = latest;
  for (const ord of ordinals) {
    if (ord === expected) {
      streak++;
      expected = ord - 1;
    } else if (ord < expected) {
      break;
    }
  }
  return streak;
}

/**
 * Why a restore failed, in a form the caller can translate.
 */
export type ImportFailure =
  | "invalid"
  | "newer"
  | "storage"
  | "capacity"
  | "wrong_passphrase"
  | "passphrase_required"
  | "corrupted";

export class ImportError extends Error {
  constructor(readonly reason: ImportFailure, message: string) {
    super(message);
    this.name = "ImportError";
  }
}

export function validateBackup(backup: unknown): asserts backup is LibraryBackup {
  if (!isRecord(backup) || backup.format !== "deutschflow-library") {
    throw new ImportError("invalid", "That file is not a DeutschFlow library export.");
  }
  if (typeof backup.version !== "number" || !Number.isInteger(backup.version) || backup.version <= 0) {
    throw new ImportError("invalid", "Invalid backup version.");
  }
  if (backup.version > LEGACY_XP_BACKUP_VERSION) {
    throw new ImportError("newer", "That backup was made by a newer version of DeutschFlow.");
  }

  // Validate structural shape
  if (
    !Array.isArray(backup.vocabulary) ||
    !Array.isArray(backup.transcripts) ||
    !Array.isArray(backup.userStats) ||
    !Array.isArray(backup.activityLog)
  ) {
    throw new ImportError("invalid", "Malformed backup structure: collections must be arrays.");
  }

  const jsonStr = JSON.stringify(backup);
  const byteLength = typeof Buffer !== "undefined"
    ? Buffer.byteLength(jsonStr, "utf8")
    : new TextEncoder().encode(jsonStr).byteLength;
  if (byteLength > MAX_BACKUP_FILE_BYTES) {
    throw new ImportError("capacity", "Backup exceeds maximum supported size limit (50 MB).");
  }
  if (backup.userStats.length > MAX_USER_STATS_ROWS) {
    throw new ImportError("invalid", `User stats count exceeds limit (${MAX_USER_STATS_ROWS}).`);
  }

  // Pre-validate all records before touching storage
  const ids = new Set<number>();
  const vocabKeys = new Set<string>();
  const vocabRemoteIds = new Set<string>();
  for (const row of backup.vocabulary) {
    if (!isRecord(row)) {
      throw new ImportError("invalid", "Vocabulary entry must be an object.");
    }
    const germanText = str(row.germanText).trim();
    const englishTranslation = str(row.englishTranslation).trim();
    if (!germanText || !englishTranslation) {
      throw new ImportError("invalid", "Vocabulary text and translation are required.");
    }
    const key = foldGermanKey(germanText);
    if (key === "__archived_deleted__") {
      throw new ImportError("invalid", "Reserved vocabulary spelling.");
    }
    if (backup.version < 4 && vocabKeys.has(key)) {
      throw new ImportError("invalid", `Duplicate canonical vocabulary key in backup: "${germanText}".`);
    }
    vocabKeys.add(key);

    if (row.id !== undefined) {
      if (!Number.isSafeInteger(row.id) || (row.id as number) <= 0 || ids.has(row.id as number)) {
        throw new ImportError("invalid", "Invalid or duplicate vocabulary id.");
      }
      ids.add(row.id as number);
    }
    if (backup.version >= 4 && !UUID_REGEX.test(str(row.remoteId).trim())) {
      throw new ImportError("invalid", "Vocabulary UUID is required.");
    }
    if (typeof row.remoteId === "string" && row.remoteId.trim()) {
      const rId = row.remoteId.trim().toLowerCase();
      if (vocabRemoteIds.has(rId)) {
        throw new ImportError("invalid", `Duplicate vocabulary remoteId in backup: "${row.remoteId}".`);
      }
      vocabRemoteIds.add(rId);
    }
    validateStrings(row, ["germanText", "englishTranslation", "exampleSentence", "article", "plural",
      "conjugation", "synonyms", "antonyms"]);
    if (row.timestamp !== undefined && (!Number.isSafeInteger(row.timestamp) || (row.timestamp as number) < 0 || (row.timestamp as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid vocabulary timestamp.");
    }
    if (row.nextReview !== undefined && (!Number.isSafeInteger(row.nextReview) || (row.nextReview as number) < 0 || (row.nextReview as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid vocabulary nextReview schedule.");
    }
    if (row.interval !== undefined && (!Number.isSafeInteger(row.interval) || (row.interval as number) < 0 || (row.interval as number) > 365)) {
      throw new ImportError("invalid", "Invalid vocabulary SRS interval (must be 0-365).");
    }
    if (row.easeFactor !== undefined && (typeof row.easeFactor !== "number" || !Number.isFinite(row.easeFactor) || normalizeBackupEase(row.easeFactor) < 1.3 || row.easeFactor > 3.0)) {
      throw new ImportError("invalid", "Invalid vocabulary easeFactor (must be 1.3-3.0).");
    }
    if (row.lastStudiedAt !== undefined && !validStudyTimestamp(row.lastStudiedAt)) {
      throw new ImportError("invalid", "Invalid lastStudiedAt timestamp.");
    }
    if (row.reviewCount !== undefined && (!Number.isSafeInteger(row.reviewCount) || (row.reviewCount as number) < 0 || (row.reviewCount as number) > 100_000)) {
      throw new ImportError("invalid", "Invalid vocabulary reviewCount.");
    }
    const interval = num(row.interval, 0);
    const reviewCount = num(row.reviewCount, 0);
    const nextReview = num(row.nextReview, 0);
    const isNewSchedule = interval === 0 && reviewCount === 0 && nextReview === 0;
    const isLearnedSchedule = interval > 0 && reviewCount > 0 && nextReview > 0;
    if (!isNewSchedule && !isLearnedSchedule) {
      throw new ImportError("invalid", "Incoherent vocabulary SRS schedule.");
    }
    if (typeof row.remoteId === "string" && row.remoteId.length > MAX_REMOTE_ID_LENGTH) {
      throw new ImportError("invalid", "Vocabulary remoteId exceeds maximum allowed length.");
    }
    if (row.lastModifiedAt !== undefined && (!Number.isSafeInteger(row.lastModifiedAt) || (row.lastModifiedAt as number) < 0 || (row.lastModifiedAt as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid vocabulary lastModifiedAt.");
    }
  }

  const transcriptRemoteIds = new Set<string>();
  const transcriptContents = new Set<string>();
  for (const row of backup.transcripts) {
    if (!isRecord(row)) {
      throw new ImportError("invalid", "Transcript entry must be an object.");
    }
    const fullText = str(row.fullText);
    if (!fullText.trim()) {
      throw new ImportError("invalid", "Transcript text is required.");
    }
    const ts = num(row.timestamp, 0);
    const contentKey = `${fullText.trim()}:${ts}`;
    if (transcriptContents.has(contentKey)) {
      throw new ImportError("invalid", "Duplicate transcript content in backup.");
    }
    transcriptContents.add(contentKey);

    if (typeof row.remoteId === "string" && row.remoteId.trim()) {
      const rId = row.remoteId.trim().toLowerCase();
      if (transcriptRemoteIds.has(rId)) {
        throw new ImportError("invalid", `Duplicate transcript remoteId in backup: "${row.remoteId}".`);
      }
      transcriptRemoteIds.add(rId);
    }
    validateStrings(row, ["fullText", "translation", "analysisJson"]);
    if (row.timestamp !== undefined && (!Number.isSafeInteger(row.timestamp) || (row.timestamp as number) < 0 || (row.timestamp as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid transcript timestamp.");
    }
    if (typeof row.remoteId === "string" && row.remoteId.length > MAX_REMOTE_ID_LENGTH) {
      throw new ImportError("invalid", "Transcript remoteId exceeds maximum allowed length.");
    }
    if (row.lastModifiedAt !== undefined && (!Number.isSafeInteger(row.lastModifiedAt) || (row.lastModifiedAt as number) < 0 || (row.lastModifiedAt as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid transcript lastModifiedAt.");
    }
  }

  const lifetimeXpLimit = backup.version >= LEGACY_XP_BACKUP_VERSION ? MAX_PORTABLE_XP : MAX_LIFETIME_XP;
  const dailyXpLimit = backup.version >= LEGACY_XP_BACKUP_VERSION ? MAX_PORTABLE_XP : MAX_DAILY_XP;

  for (const row of backup.userStats) {
    if (!isRecord(row)) {
      throw new ImportError("invalid", "User stats entry must be an object.");
    }
    if (row.xp !== undefined && (!Number.isSafeInteger(row.xp) || (row.xp as number) < 0 || (row.xp as number) > lifetimeXpLimit)) {
      throw new ImportError("invalid", "Invalid user stats XP.");
    }
    if (row.streak !== undefined && (!Number.isSafeInteger(row.streak) || (row.streak as number) < 0 || (row.streak as number) > 10_000)) {
      throw new ImportError("invalid", "Invalid user stats streak.");
    }
    if (row.lastActivityTimestamp !== undefined && (!Number.isSafeInteger(row.lastActivityTimestamp) || (row.lastActivityTimestamp as number) < 0 || (row.lastActivityTimestamp as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid user stats timestamp.");
    }
  }

  const activityDates = new Set<string>();
  for (const row of backup.activityLog) {
    if (!isRecord(row)) {
      throw new ImportError("invalid", "Activity log entry must be an object.");
    }
    const date = str(row.date);
    if (!isValidCalendarDate(date)) {
      throw new ImportError("invalid", `Invalid calendar date in activity log: "${date}".`);
    }
    if (activityDates.has(date)) {
      throw new ImportError("invalid", `Duplicate activity log date in backup: "${date}".`);
    }
    activityDates.add(date);
    if (row.xpGained !== undefined && (!Number.isSafeInteger(row.xpGained) || (row.xpGained as number) < 0 || (row.xpGained as number) > dailyXpLimit)) {
      throw new ImportError("invalid", "Invalid activity log xpGained.");
    }
    if (row.xpAwards !== undefined) {
      if (backup.version < 3 || !isRecord(row.xpAwards)) {
        throw new ImportError("invalid", "Invalid XP awards.");
      }
      let sum = 0;
      for (const [id, amount] of Object.entries(row.xpAwards)) {
        if (!XP_AWARD_ID.test(id) || typeof amount !== "number" || !Number.isSafeInteger(amount) || amount <= 0 || amount > MAX_DAILY_XP) {
          throw new ImportError("invalid", "Invalid XP award.");
        }
        sum += amount;
        if (sum > num(row.xpGained, 0)) throw new ImportError("invalid", "XP awards exceed daily XP.");
      }
    }
    if (row.timestamp !== undefined && (!Number.isSafeInteger(row.timestamp) || (row.timestamp as number) < 0 || (row.timestamp as number) > MAX_FUTURE_TIMESTAMP)) {
      throw new ImportError("invalid", "Invalid activity log timestamp.");
    }
  }

  for (const collection of ["reviewEvents", "roleplayMessages"] as const) {
    if ((backup.version >= 2 || backup[collection] !== undefined) && !Array.isArray(backup[collection])) {
      throw new ImportError("invalid", `${collection} must be an array.`);
    }
  }

  const reviewRemoteIds = new Set<string>();
  for (const row of (backup.reviewEvents ?? []) as unknown[]) {
    if (!isRecord(row) || !["AGAIN", "HARD", "GOOD", "EASY"].includes(str(row.rating)) ||
      typeof row.isExtraPractice !== "boolean" || !UUID_REGEX.test(str(row.remoteId))) {
      throw new ImportError("invalid", "Invalid review event.");
    }
    const rId = str(row.remoteId).toLowerCase();
    if (reviewRemoteIds.has(rId)) {
      throw new ImportError("invalid", `Duplicate review event remoteId in backup: "${row.remoteId}".`);
    }
    reviewRemoteIds.add(rId);
    if (row.vocabularyId !== null && row.vocabularyId !== undefined) {
      if (!Number.isSafeInteger(row.vocabularyId) || (row.vocabularyId as number) < 0) {
        throw new ImportError("invalid", "Invalid review vocabularyId.");
      }
    }
    for (const field of ["scheduledDays", "actualDays", "reviewedAtTimestamp"]) {
      if (!Number.isSafeInteger(row[field]) || (row[field] as number) < 0) {
        throw new ImportError("invalid", `Invalid review ${field}.`);
      }
    }
    if ((row.scheduledDays as number) > 365 || (row.reviewedAtTimestamp as number) > MAX_FUTURE_TIMESTAMP) {
      throw new ImportError("invalid", "Invalid review schedule or timestamp.");
    }
  }
  const positions = new Set<number>();
  let scenario: string | undefined;
  for (const row of (backup.roleplayMessages ?? []) as unknown[]) {
    if (!isRecord(row) || !["user", "assistant"].includes(str(row.role)) ||
      !str(row.content).trim() || !str(row.scenario).trim() ||
      !Number.isSafeInteger(row.position) || (row.position as number) < 0 ||
      positions.has(row.position as number) || !Number.isSafeInteger(row.timestamp) ||
      (row.timestamp as number) < 0 || (row.timestamp as number) > MAX_FUTURE_TIMESTAMP ||
      (scenario !== undefined && scenario !== row.scenario)) {
      throw new ImportError("invalid", "Invalid roleplay conversation.");
    }
    validateStrings(row, ["content", "scenario"]);
    if (row.translation !== null) validateStrings(row, ["translation"]);
    positions.add(row.position as number);
    scenario = row.scenario as string;
  }
}

function validateStrings(row: Record<string, unknown>, fields: string[]): void {
  for (const field of fields) {
    if (row[field] !== undefined && typeof row[field] !== "string") {
      throw new ImportError("invalid", `Invalid ${field}: expected text.`);
    }
  }
}

export async function importLibrary(
  db: DeutschFlowDB,
  backup: unknown,
  passphrase?: string
): Promise<ImportResult> {
  let parsedBackup: unknown = backup;

  if (typeof backup === "string") {
    const trimmed = backup.trim();
    const strByteLength = typeof Buffer !== "undefined"
      ? Buffer.byteLength(trimmed, "utf8")
      : new TextEncoder().encode(trimmed).byteLength;
    if (strByteLength > MAX_ENCRYPTED_BACKUP_FILE_BYTES) {
      throw new ImportError("capacity", "Backup file exceeds maximum allowed size.");
    }
    if (!trimmed.startsWith("{")) {
      throw new ImportError("invalid", "That file is not a DeutschFlow library export.");
    }
    try {
      parsedBackup = JSON.parse(trimmed);
    } catch {
      throw new ImportError("invalid", "Malformed JSON payload.");
    }
  }

  if (isEncryptedBackup(parsedBackup)) {
    const decryptedPlain = await decryptBackup(parsedBackup, passphrase);
    try {
      parsedBackup = JSON.parse(decryptedPlain);
    } catch {
      throw new ImportError("corrupted", "Decrypted backup is not valid JSON.");
    }
  }

  validateBackup(parsedBackup);
  const vocabularyIds = new Map<Record<string, unknown>, string>();
  // WebCrypto can suspend outside the IndexedDB transaction without closing it.
  for (const row of parsedBackup.vocabulary) {
    if (!isRecord(row)) continue;
    const remoteId = str(row.remoteId).trim().toLowerCase();
    if (UUID_REGEX.test(remoteId)) {
      vocabularyIds.set(row, remoteId);
      continue;
    }
    const identity = [str(row.germanText).trim(), str(row.englishTranslation).trim(), str(row.article)];
    const seed = "deutschflow-vocabulary:" + identity.map((value) => `${value.length}:${value}`).join("");
    const bytes = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(seed)));
    bytes[6] = (bytes[6] & 15) | 128;
    bytes[8] = (bytes[8] & 63) | 128;
    const hex = Array.from(bytes.subarray(0, 16), (byte) => byte.toString(16).padStart(2, "0")).join("");
    vocabularyIds.set(row, `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`);
  }
  const result: ImportResult = {
    vocabularyAdded: 0,
    vocabularyMerged: 0,
    transcriptsAdded: 0,
    reviewEventsAdded: 0,
    roleplayMessagesAdded: 0,
    roleplayMessagesSkipped: 0,
  };

  try {
    await db.transaction(
      "rw",
      [db.vocabulary, db.transcripts, db.userStats, db.activityLog, db.reviewEvents, db.roleplayMessages],
      () => applyImport(db, parsedBackup as LibraryBackup, result, vocabularyIds)
    );
  } catch (err) {
    if (err instanceof ImportError) throw err;
    throw new ImportError("storage", err instanceof Error ? err.message : "Storage error during import.");
  }

  return result;
}

/** The body of [importLibrary], run inside its transaction. */
async function applyImport(
  db: DeutschFlowDB,
  backup: LibraryBackup,
  result: ImportResult,
  incomingVocabularyIds: ReadonlyMap<Record<string, unknown>, string>,
): Promise<void> {
  const vocabulary = Array.isArray(backup.vocabulary) ? backup.vocabulary : [];
  const vocabularyIds = new Map<number, number>();

  // Pre-index latest schedule-governing reviewedAtTimestamp per vocabulary ID from incoming review events
  const incomingMaxReviewByVocabId = new Map<number, number>();
  for (const event of backup.reviewEvents ?? []) {
    if (
      isRecord(event) &&
      typeof event.vocabularyId === "number" &&
      (!event.isExtraPractice || event.rating === "AGAIN") &&
      validStudyTimestamp(event.reviewedAtTimestamp)
    ) {
      const cur = incomingMaxReviewByVocabId.get(event.vocabularyId) ?? 0;
      if (event.reviewedAtTimestamp > cur) {
        incomingMaxReviewByVocabId.set(event.vocabularyId, event.reviewedAtTimestamp);
      }
    }
  }

  // Pre-index latest schedule-governing reviewedAtTimestamp per vocabulary ID from existing review events
  const existingReviewEvents = await db.reviewEvents.toArray();
  const existingMaxReviewByVocabId = new Map<number, number>();
  for (const event of existingReviewEvents) {
    if (
      typeof event.vocabularyId === "number" &&
      (!event.isExtraPractice || event.rating === "AGAIN") &&
      validStudyTimestamp(event.reviewedAtTimestamp)
    ) {
      const cur = existingMaxReviewByVocabId.get(event.vocabularyId) ?? 0;
      if (event.reviewedAtTimestamp > cur) {
        existingMaxReviewByVocabId.set(event.vocabularyId, event.reviewedAtTimestamp);
      }
    }
  }

  // Pre-load all existing vocabulary into an in-memory index for fast O(1) matching
  const existingVocab = await db.vocabulary.toArray();
  const existingByKey = new Map<string, VocabularyEntry[]>();
  const existingByRemoteId = new Map<string, VocabularyEntry[]>();
  for (const card of existingVocab) {
    if (backup.version < 4) {
      const bySpelling = existingByKey.get(card.germanTextKey);
      if (bySpelling) bySpelling.push(card);
      else existingByKey.set(card.germanTextKey, [card]);
    }
    const remoteId = card.remoteId?.toLowerCase();
    if (remoteId) {
      const matches = existingByRemoteId.get(remoteId);
      if (matches) matches.push(card);
      else existingByRemoteId.set(remoteId, [card]);
    }
  }
  const matchedIds = new Set<number>();

  const vocabToPut: VocabularyEntry[] = [];
  const vocabToAdd: Omit<VocabularyEntry, "id">[] = [];
  const vocabToAddOriginalIds: (number | undefined)[] = [];

  for (const row of vocabulary) {
    if (!isRecord(row)) continue;
    const germanText = str(row.germanText).trim();
    const englishTranslation = str(row.englishTranslation).trim();
    if (!germanText || !englishTranslation) continue;

    const key = foldGermanKey(germanText);
    const incomingRemoteId = incomingVocabularyIds.get(row)!;
    const incomingLastModifiedAt = num(row.lastModifiedAt, num(row.timestamp, 0));
    const incomingOriginalId = typeof row.id === "number" ? row.id : undefined;
    const incomingMaxReview = incomingOriginalId !== undefined ? (incomingMaxReviewByVocabId.get(incomingOriginalId) ?? 0) : 0;
    const incomingLastStudiedAt = Math.max(num(row.lastStudiedAt, 0), incomingMaxReview);

    const storedId = str(row.remoteId).trim().toLowerCase();
    const idMatches = existingByRemoteId.get(incomingRemoteId) ?? existingByRemoteId.get(storedId) ?? [];
    if (idMatches.length > 1) {
      throw new ImportError("invalid", "Multiple local cards have the same vocabulary identity.");
    }
    const idMatch = idMatches[0];
    const spellingMatches = idMatch || UUID_REGEX.test(storedId) ? [] : existingByKey.get(key)?.filter((card) =>
      sameVocabularySense(card, { germanText, englishTranslation, article: str(row.article) })
    ) ?? [];
    const existing = idMatch ?? (spellingMatches.length === 1 ? spellingMatches[0] : undefined);

    if (existing) {
      if (existing.id !== undefined) {
        if (matchedIds.has(existing.id)) {
          throw new ImportError("invalid", "Multiple backup cards match the same vocabulary card.");
        }
        matchedIds.add(existing.id);
      }
      result.vocabularyMerged++;
      const existingMaxReview = existing.id !== undefined ? (existingMaxReviewByVocabId.get(existing.id) ?? 0) : 0;
      const existingLastStudiedAt = Math.max(
        validStudyTimestamp(existing.lastStudiedAt) ? existing.lastStudiedAt : 0,
        existingMaxReview,
      );

      const incomingIsNewer = incomingLastModifiedAt > (existing.lastModifiedAt || 0);

      const incomingSchedule = {
        nextReview: num(row.nextReview, 0),
        interval: num(row.interval, 0),
        easeFactor: normalizeBackupEase(num(row.easeFactor, 2.5)),
        reviewCount: num(row.reviewCount, 0),
        lastModifiedAt: incomingLastModifiedAt,
        lastStudiedAt: incomingLastStudiedAt || undefined,
      };
      const scheduleWinner = withFurthestScheduleOf({ ...existing, lastStudiedAt: existingLastStudiedAt || undefined }, incomingSchedule, Date.now(), {
        survivorLastStudiedAt: existingLastStudiedAt,
        otherLastStudiedAt: incomingLastStudiedAt,
      });

      const merged: VocabularyEntry = {
        ...existing,
        id: existing.id,
        germanText: incomingIsNewer && germanText ? germanText : existing.germanText,
        germanTextKey: foldGermanKey(incomingIsNewer && germanText ? germanText : existing.germanText),
        englishTranslation: incomingIsNewer
          ? (englishTranslation || existing.englishTranslation)
          : (existing.englishTranslation || englishTranslation),
        exampleSentence: incomingIsNewer
          ? (str(row.exampleSentence) || existing.exampleSentence)
          : (existing.exampleSentence || str(row.exampleSentence)),
        // "none" means "not a noun", not a value: it never overwrites a real article
        // (same rule as Android's VocabularyEntity.mergedWith and repository.ts).
        article: incomingIsNewer
          ? (realArticle(row.article) || existing.article)
          : (realArticle(existing.article) || realArticle(row.article) || existing.article),
        plural: incomingIsNewer
          ? (str(row.plural) || existing.plural)
          : (existing.plural || str(row.plural)),
        conjugation: incomingIsNewer
          ? (str(row.conjugation) || existing.conjugation)
          : (existing.conjugation || str(row.conjugation)),
        synonyms: incomingIsNewer
          ? (str(row.synonyms) || existing.synonyms)
          : (existing.synonyms || str(row.synonyms)),
        antonyms: incomingIsNewer
          ? (str(row.antonyms) || existing.antonyms)
          : (existing.antonyms || str(row.antonyms)),
        timestamp: Math.max(existing.timestamp, num(row.timestamp, 0)),
        remoteId: existing.remoteId || incomingRemoteId,
        lastModifiedAt: Math.max(existing.lastModifiedAt || 0, incomingLastModifiedAt),
        lastStudiedAt: scheduleWinner.lastStudiedAt || Math.max(existingLastStudiedAt, incomingLastStudiedAt) || undefined,
        nextReview: scheduleWinner.nextReview,
        interval: scheduleWinner.interval,
        easeFactor: scheduleWinner.easeFactor,
        reviewCount: scheduleWinner.reviewCount,
      };
      vocabToPut.push(merged);
      if (typeof row.id === "number" && existing.id !== undefined) {
        vocabularyIds.set(row.id, existing.id);
      }
    } else {
      result.vocabularyAdded++;
      const entry: Omit<VocabularyEntry, "id"> = {
        germanText,
        germanTextKey: key,
        englishTranslation,
        timestamp: num(row.timestamp, Date.now()),
        exampleSentence: str(row.exampleSentence),
        article: str(row.article),
        plural: str(row.plural),
        conjugation: str(row.conjugation),
        synonyms: str(row.synonyms),
        antonyms: str(row.antonyms),
        nextReview: num(row.nextReview, 0),
        interval: num(row.interval, 0),
        easeFactor: normalizeBackupEase(num(row.easeFactor, 2.5)),
        reviewCount: num(row.reviewCount, 0),
        remoteId: incomingRemoteId,
        lastModifiedAt: incomingLastModifiedAt,
        lastStudiedAt: incomingLastStudiedAt || undefined,
      };
      vocabToAdd.push(entry);
      vocabToAddOriginalIds.push(typeof row.id === "number" ? row.id : undefined);
    }
  }

  // Batch insert/update vocabulary in chunks of 500
  const CHUNK_SIZE = 500;
  for (let i = 0; i < vocabToPut.length; i += CHUNK_SIZE) {
    await db.vocabulary.bulkPut(vocabToPut.slice(i, i + CHUNK_SIZE));
  }
  for (let i = 0; i < vocabToAdd.length; i += CHUNK_SIZE) {
    const chunk = vocabToAdd.slice(i, i + CHUNK_SIZE);
    const chunkOriginalIds = vocabToAddOriginalIds.slice(i, i + CHUNK_SIZE);
    const addedIds = await db.vocabulary.bulkAdd(chunk, { allKeys: true });
    for (let j = 0; j < chunk.length; j++) {
      const origId = chunkOriginalIds[j];
      const newId = addedIds[j] as number;
      if (origId !== undefined && newId !== undefined) {
        vocabularyIds.set(origId, newId);
      }
    }
  }

  const transcripts = Array.isArray(backup.transcripts) ? backup.transcripts : [];
  if (transcripts.length > 0) {
    const existing = await db.transcripts.toArray();
    const knownRemoteIds = new Map(existing.map((t) => [t.remoteId, t]));
    const knownContent = new Map(existing.map((t) => [`${t.fullText.trim()}:${t.timestamp}`, t]));

    const transcriptsToPut: TranscriptEntry[] = [];
    const transcriptsToAdd: Omit<TranscriptEntry, "id">[] = [];

    for (const row of transcripts) {
      if (!isRecord(row)) continue;
      const fullText = str(row.fullText).trim();
      if (!fullText) continue;
      const ts = num(row.timestamp, 0);
      const remoteId = sanitizeRemoteId(row.remoteId, fullText, ts);
      const contentKey = `${fullText}:${ts}`;
      const current = knownRemoteIds.get(remoteId) ?? knownContent.get(contentKey);
      const incomingModified = num(row.lastModifiedAt, ts);
      const analysis = { translation: str(row.translation), analysisJson: str(row.analysisJson) };

      if (current) {
        const incomingIsNewer = incomingModified > current.lastModifiedAt;
        const merged = {
          ...current,
          translation: incomingIsNewer ? analysis.translation || current.translation : current.translation || analysis.translation,
          analysisJson: incomingIsNewer ? analysis.analysisJson || current.analysisJson : current.analysisJson || analysis.analysisJson,
          lastModifiedAt: Math.max(current.lastModifiedAt, incomingModified),
        };
        transcriptsToPut.push(merged);
        knownRemoteIds.set(merged.remoteId, merged);
        knownContent.set(contentKey, merged);
      } else {
        const entry: Omit<TranscriptEntry, "id"> = {
          fullText,
          timestamp: ts,
          remoteId,
          lastModifiedAt: incomingModified,
          ...analysis,
        };
        transcriptsToAdd.push(entry);
        result.transcriptsAdded++;
      }
    }

    for (let i = 0; i < transcriptsToPut.length; i += CHUNK_SIZE) {
      await db.transcripts.bulkPut(transcriptsToPut.slice(i, i + CHUNK_SIZE));
    }
    for (let i = 0; i < transcriptsToAdd.length; i += CHUNK_SIZE) {
      await db.transcripts.bulkAdd(transcriptsToAdd.slice(i, i + CHUNK_SIZE));
    }
  }

  const knownEvents = new Set((await db.reviewEvents.toArray()).map((event) => event.remoteId.toLowerCase()));
  const eventsToAdd: Omit<ReviewEventEntry, "id">[] = [];
  for (const row of backup.reviewEvents ?? []) {
    if (!isRecord(row)) continue;
    const remoteId = str(row.remoteId).toLowerCase();
    if (knownEvents.has(remoteId)) continue;
    const rawVocabId = row.vocabularyId;
    let targetVocabId: number | null = null;
    if (typeof rawVocabId === "number" && rawVocabId > 0) {
      targetVocabId = vocabularyIds.get(rawVocabId) ?? null;
    }
    eventsToAdd.push({
      vocabularyId: targetVocabId,
      rating: row.rating as "AGAIN" | "HARD" | "GOOD" | "EASY",
      scheduledDays: row.scheduledDays as number,
      actualDays: row.actualDays as number,
      reviewedAtTimestamp: row.reviewedAtTimestamp as number,
      isExtraPractice: row.isExtraPractice as boolean,
      remoteId,
    });
    knownEvents.add(remoteId);
  }
  for (let i = 0; i < eventsToAdd.length; i += CHUNK_SIZE) {
    await db.reviewEvents.bulkAdd(eventsToAdd.slice(i, i + CHUNK_SIZE));
  }
  result.reviewEventsAdded = eventsToAdd.length;

  if (backup.roleplayMessages?.length) {
    const roleplayToAdd: Omit<RoleplayMessageEntry, "id">[] = [];
    for (const row of backup.roleplayMessages) {
      if (!isRecord(row)) continue;
      roleplayToAdd.push({
        position: row.position as number,
        scenario: str(row.scenario),
        role: row.role as "user" | "assistant",
        content: str(row.content),
        translation: typeof row.translation === "string" ? row.translation : undefined,
        timestamp: row.timestamp as number,
      });
    }

    const existingRoleplay = await db.roleplayMessages.orderBy("position").toArray();
    const isSameConversation =
      existingRoleplay.length === roleplayToAdd.length &&
      existingRoleplay.every(
        (existing, idx) =>
          existing.position === roleplayToAdd[idx].position &&
          existing.role === roleplayToAdd[idx].role &&
          existing.content === roleplayToAdd[idx].content &&
          existing.scenario === roleplayToAdd[idx].scenario
      );

    if (!isSameConversation) {
      const hasLocalUserTurns = existingRoleplay.some((m) => m.role === "user");
      if (existingRoleplay.length === 0 || !hasLocalUserTurns) {
        if (existingRoleplay.length > 0) {
          await db.roleplayMessages.clear();
        }
        for (let i = 0; i < roleplayToAdd.length; i += CHUNK_SIZE) {
          await db.roleplayMessages.bulkAdd(roleplayToAdd.slice(i, i + CHUNK_SIZE));
        }
        result.roleplayMessagesAdded = roleplayToAdd.length;
      } else {
        result.roleplayMessagesSkipped = roleplayToAdd.length;
      }
    }
  }

  const activity = Array.isArray(backup.activityLog) ? backup.activityLog : [];
  if (activity.length > 0) {
    const existingActivity = await db.activityLog.toArray();
    const existingByDate = new Map(existingActivity.map((a) => [a.date, a]));
    const activityToPut: ActivityEntry[] = [];

    for (const row of activity) {
      if (!isRecord(row)) continue;
      const date = str(row.date);
      if (!isValidCalendarDate(date)) continue;
      const existing = existingByDate.get(date);
      const incomingActivity: ActivityEntry = {
        date,
        xpGained: num(row.xpGained, 0),
        timestamp: num(row.timestamp, 0),
        ...(row.xpAwards ? { xpAwards: row.xpAwards as Record<string, number> } : {}),
      };
      const merged = existing ? mergeActivity(existing, incomingActivity) : incomingActivity;
      activityToPut.push(merged);
      existingByDate.set(date, merged);
    }
    for (let i = 0; i < activityToPut.length; i += CHUNK_SIZE) {
      await db.activityLog.bulkPut(activityToPut.slice(i, i + CHUNK_SIZE));
    }
  }

  const stats = Array.isArray(backup.userStats) ? backup.userStats : [];
  const incoming = stats.find(isRecord);
  const current = await db.userStats.where("id").equals(1).first();
  const allActivities = await db.activityLog.toArray();
  const activeDates = allActivities.filter((a) => a.xpGained > 0).map((a) => a.date);

  let mergedStreak: number;
  let mergedLastActivity: number;

  if (activeDates.length > 0) {
    mergedStreak = calculateStreakFromDates(activeDates);
    const today = new Date();
    const maxStreakOrdinal = Math.floor(
      Date.UTC(today.getFullYear(), today.getMonth(), today.getDate()) / 86_400_000
    ) + 1;
    const eligibleOrdinals = activeDates
      .map(parseDateToOrdinal)
      .filter((ord) => ord <= maxStreakOrdinal);
    const latestOrdinal = eligibleOrdinals.length > 0
      ? Math.max(...eligibleOrdinals)
      : Math.max(...activeDates.map(parseDateToOrdinal));
    const latestActivityTs = Math.max(
      0,
      ...allActivities
        .filter((a) => a.xpGained > 0 && parseDateToOrdinal(a.date) === latestOrdinal)
        .map((a) => a.timestamp)
    );
    mergedLastActivity = Math.max(
      current?.lastActivityTimestamp ?? 0,
      num(incoming?.lastActivityTimestamp, 0),
      latestActivityTs,
    );
    if (mergedLastActivity === 0 && mergedStreak > 0) {
      const latestDateStr = allActivities.find(
        (a) => a.xpGained > 0 && parseDateToOrdinal(a.date) === latestOrdinal
      )?.date;
      if (latestDateStr) {
        const [y, m, d] = latestDateStr.split("-").map((n) => Number.parseInt(n, 10));
        mergedLastActivity = new Date(y, m - 1, d).getTime();
      }
    }
  } else {
    const currentTs = current?.lastActivityTimestamp ?? 0;
    const incomingTs = num(incoming?.lastActivityTimestamp, 0);
    if (incomingTs > currentTs) {
      mergedStreak = num(incoming?.streak, 0);
      mergedLastActivity = incomingTs;
    } else {
      mergedStreak = current?.streak ?? num(incoming?.streak, 0);
      mergedLastActivity = currentTs || incomingTs;
    }
  }

  const loggedXpLimit = allActivities.reduce((limit, day) => Math.max(limit, day.xpGained), MAX_LIFETIME_XP);
  await db.userStats.put({
    id: 1,
    xp: Math.max(
      current?.xp ?? 0,
      num(incoming?.xp, 0),
      Math.min(loggedXpLimit, allActivities.reduce((total, day) => total + day.xpGained, 0)),
    ),
    streak: mergedStreak,
    lastActivityTimestamp: mergedLastActivity,
  });
}

/**
 * Asks the browser to stop treating this origin's storage as disposable.
 *
 * Best-effort by design: Chrome grants it silently for an installed PWA, Firefox
 * prompts, Safari ignores it. Called after the first write rather than on load, so
 * a browser that does prompt does it at a moment the user is doing something worth
 * keeping.
 */
export async function requestPersistentStorage(): Promise<boolean> {
  try {
    if (typeof navigator === "undefined" || !navigator.storage?.persist) return false;
    if (await navigator.storage.persisted()) return true;
    return await navigator.storage.persist();
  } catch {
    return false;
  }
}

export function toBase64(bytes: Uint8Array): string {
  if (typeof Buffer !== "undefined") {
    return Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength).toString("base64");
  }
  let binary = "";
  const len = bytes.byteLength;
  for (let i = 0; i < len; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

export function fromBase64(base64: string): Uint8Array {
  const trimmed = base64.trim();
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(trimmed) || trimmed.length % 4 !== 0) {
    throw new Error("Invalid base64 encoding");
  }
  if (typeof Buffer !== "undefined") {
    const buf = Buffer.from(trimmed, "base64");
    const arr = new Uint8Array(buf.length);
    arr.set(buf);
    return arr;
  }
  const binary = atob(trimmed);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export function isEncryptedBackup(json: unknown): json is EncryptedBackupEnvelope {
  return isRecord(json) && json.format === ENCRYPTED_BACKUP_FORMAT;
}

export async function encryptBackup(plainJson: string, passphrase: string): Promise<string> {
  if (!passphrase || !passphrase.length) {
    throw new ImportError("passphrase_required", "Passphrase is required to encrypt backup.");
  }
  const plainBytes = new TextEncoder().encode(plainJson);
  if (plainBytes.byteLength > MAX_PLAINTEXT_BACKUP_BYTES) {
    throw new ImportError("capacity", "Plaintext backup exceeds maximum supported size (50 MB).");
  }

  const salt = new Uint8Array(SALT_LENGTH_BYTES);
  const iv = new Uint8Array(IV_LENGTH_BYTES);
  crypto.getRandomValues(salt);
  crypto.getRandomValues(iv);

  const baseKey = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(passphrase),
    "PBKDF2",
    false,
    ["deriveKey"]
  );

  const derivedKey = await crypto.subtle.deriveKey(
    {
      name: "PBKDF2",
      salt,
      iterations: ITERATIONS,
      hash: "SHA-256",
    },
    baseKey,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"]
  );

  const cipherBuffer = await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv,
      tagLength: TAG_LENGTH_BITS,
    },
    derivedKey,
    plainBytes
  );

  const envelope: EncryptedBackupEnvelope = {
    format: ENCRYPTED_BACKUP_FORMAT,
    version: ENCRYPTED_BACKUP_VERSION,
    kdf: KDF_ALGORITHM,
    iterations: ITERATIONS,
    salt: toBase64(salt),
    iv: toBase64(iv),
    ciphertext: toBase64(new Uint8Array(cipherBuffer)),
  };

  return JSON.stringify(envelope, null, 2);
}

export async function decryptBackup(
  encryptedJson: unknown,
  passphrase?: string | null
): Promise<string> {
  if (!passphrase || !passphrase.length) {
    throw new ImportError("passphrase_required", "Passphrase is required for encrypted backup.");
  }

  if (!isRecord(encryptedJson) || encryptedJson.format !== ENCRYPTED_BACKUP_FORMAT) {
    throw new ImportError("invalid", "Not an encrypted DeutschFlow backup.");
  }

  if (typeof encryptedJson.version !== "number" || !Number.isInteger(encryptedJson.version)) {
    throw new ImportError("invalid", "Missing or invalid encrypted backup version.");
  }

  if (encryptedJson.version <= 0 || encryptedJson.version > ENCRYPTED_BACKUP_VERSION) {
    throw new ImportError("newer", `Encrypted backup version ${encryptedJson.version} is not supported.`);
  }

  const kdf = encryptedJson.kdf ?? KDF_ALGORITHM;
  if (kdf !== KDF_ALGORITHM) {
    throw new ImportError("invalid", `Unsupported KDF algorithm: ${kdf}`);
  }

  const saltStr = str(encryptedJson.salt).trim();
  const ivStr = str(encryptedJson.iv).trim();
  const ciphertextStr = str(encryptedJson.ciphertext).trim();

  if (!saltStr || !ivStr || !ciphertextStr || encryptedJson.iterations === undefined) {
    throw new ImportError("corrupted", "Encrypted backup is missing cryptographic fields.");
  }

  const iterations = encryptedJson.iterations;
  if (
    typeof iterations !== "number" ||
    !Number.isInteger(iterations) ||
    iterations < MIN_ITERATIONS ||
    iterations > MAX_ITERATIONS
  ) {
    throw new ImportError(
      "invalid",
      `Invalid PBKDF2 iterations: ${iterations} (allowed range: ${MIN_ITERATIONS}..${MAX_ITERATIONS}).`
    );
  }

  if (ciphertextStr.length > MAX_BASE64_CIPHERTEXT_LENGTH) {
    throw new ImportError("capacity", "Ciphertext exceeds maximum supported size (50 MB plaintext).");
  }

  let salt: Uint8Array;
  let iv: Uint8Array;
  let ciphertext: Uint8Array;

  try {
    salt = fromBase64(saltStr);
  } catch {
    throw new ImportError("corrupted", "Invalid salt encoding.");
  }

  try {
    iv = fromBase64(ivStr);
  } catch {
    throw new ImportError("corrupted", "Invalid IV encoding.");
  }

  try {
    ciphertext = fromBase64(ciphertextStr);
  } catch {
    throw new ImportError("corrupted", "Invalid ciphertext encoding.");
  }

  if (salt.byteLength < MIN_SALT_BYTES || salt.byteLength > MAX_SALT_BYTES) {
    throw new ImportError("corrupted", `Invalid salt size: ${salt.byteLength} bytes.`);
  }

  if (iv.byteLength !== IV_LENGTH_BYTES) {
    throw new ImportError("corrupted", `Invalid IV size: ${iv.byteLength} bytes (expected ${IV_LENGTH_BYTES}).`);
  }

  if (ciphertext.byteLength === 0) {
    throw new ImportError("corrupted", "Ciphertext is empty.");
  }

  if (ciphertext.byteLength > MAX_CIPHERTEXT_BYTES) {
    throw new ImportError("capacity", "Ciphertext exceeds maximum supported size (50 MB plaintext).");
  }

  try {
    const baseKey = await crypto.subtle.importKey(
      "raw",
      new TextEncoder().encode(passphrase),
      "PBKDF2",
      false,
      ["deriveKey"]
    );

    const derivedKey = await crypto.subtle.deriveKey(
      {
        name: "PBKDF2",
        salt: salt as BufferSource,
        iterations,
        hash: "SHA-256",
      },
      baseKey,
      { name: "AES-GCM", length: 256 },
      false,
      ["encrypt", "decrypt"]
    );

    const plainBuffer = await crypto.subtle.decrypt(
      {
        name: "AES-GCM",
        iv: iv as BufferSource,
        tagLength: TAG_LENGTH_BITS,
      },
      derivedKey,
      ciphertext as BufferSource
    );

    if (plainBuffer.byteLength > MAX_PLAINTEXT_BACKUP_BYTES) {
      throw new ImportError("capacity", "Decrypted backup exceeds maximum supported plaintext size (50 MB).");
    }

    return new TextDecoder().decode(plainBuffer);
  } catch (err) {
    if (err instanceof ImportError) throw err;
    throw new ImportError("wrong_passphrase", "Incorrect passphrase or corrupted backup.");
  }
}

