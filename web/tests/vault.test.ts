import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import "fake-indexeddb/auto";
import {
  decryptApiKey,
  encryptApiKey,
  getOrCreateKey,
  resetVaultMemoryCacheForTesting,
} from "@/lib/db/vault";

describe("vault — KeystoreCipher port", () => {
  beforeEach(async () => {
    resetVaultMemoryCacheForTesting();
    // Delete database to test from empty vault
    await new Promise<void>((resolve) => {
      const req = indexedDB.deleteDatabase("deutschflow-vault");
      req.onsuccess = () => resolve();
      req.onerror = () => resolve();
      req.onblocked = () => resolve();
    });
  });

  it("round-trips a key through AES-GCM", async () => {
    const ciphertext = await encryptApiKey("gsk_test_abc123");
    expect(ciphertext).not.toBeNull();
    expect(await decryptApiKey(ciphertext!)).toBe("gsk_test_abc123");
  });

  it("never lets the plaintext appear in the stored value", async () => {
    const plain = "gsk_very_secret_key_material";
    const ciphertext = (await encryptApiKey(plain))!;
    expect(ciphertext).not.toContain(plain);
    // The vault's own file should hold no plaintext either: the value in the
    // settings row is exactly this ciphertext.
    expect(ciphertext).toMatch(/^[A-Za-z0-9+/]+=*$/);
  });

  it("returns null for undecryptable values instead of crashing", async () => {
    expect(await decryptApiKey("garbage")).toBeNull();
    expect(await decryptApiKey("")).toBeNull();
  });

  it("produces a different ciphertext per encryption (fresh IV)", async () => {
    const a = await encryptApiKey("same-key");
    const b = await encryptApiKey("same-key");
    expect(a).not.toBe(b);
  });

  it("reuses an existing key across sequential calls", async () => {
    const key1 = await getOrCreateKey();
    resetVaultMemoryCacheForTesting();
    const key2 = await getOrCreateKey();

    // Verify both keys are identical by encrypting with key1 and decrypting with key2
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const data = new TextEncoder().encode("secret");
    const encrypted = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key1, data);
    const decrypted = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, key2, encrypted);
    expect(new TextDecoder().decode(decrypted)).toBe("secret");
  });

  it("two simultaneous first callers converge on ONE stored key", async () => {
    // Both callers start with an empty vault and empty memory cache
    const [keyA, keyB] = await Promise.all([getOrCreateKey(), getOrCreateKey()]);

    // Encrypt with keyA, decrypt with keyB to prove convergence
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const data = new TextEncoder().encode("concurrent-secret");
    const encrypted = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, keyA, data);
    const decrypted = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, keyB, encrypted);
    expect(new TextDecoder().decode(decrypted)).toBe("concurrent-secret");
  });

  it("two concurrent callers without in-memory memoization converge via store.add constraint conflict", async () => {
    // To simulate cross-tab concurrency where each tab has its own memory cache:
    // We invoke two calls where memory cache is cleared before each gets its candidate
    const p1 = getOrCreateKey();
    resetVaultMemoryCacheForTesting();
    const p2 = getOrCreateKey();

    const [key1, key2] = await Promise.all([p1, p2]);
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const data = new TextEncoder().encode("cross-tab-secret");
    const encrypted = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key1, data);
    const decrypted = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, key2, encrypted);
    expect(new TextDecoder().decode(decrypted)).toBe("cross-tab-secret");
  });

  it("never falls back to plaintext if encryption fails", async () => {
    expect(await encryptApiKey("")).toBeNull();
  });

  describe("Round 2: failure paths settle and recover", () => {
    afterEach(() => vi.restoreAllMocks());

    it("rejects when the vault cannot be opened, then succeeds on retry", async () => {
      const realOpen = indexedDB.open.bind(indexedDB);
      let calls = 0;
      vi.spyOn(indexedDB, "open").mockImplementation(((n: string, v?: number) => {
        calls++;
        if (calls === 1) {
          const req = {} as IDBOpenDBRequest;
          queueMicrotask(() => {
            Object.defineProperty(req, "error", { value: new DOMException("denied", "SecurityError") });
            req.onerror?.(new Event("error"));
          });
          return req;
        }
        return realOpen(n, v);
      }) as typeof indexedDB.open);

      await expect(getOrCreateKey()).rejects.toBeTruthy();
      // The failed attempt must not be memoized forever.
      const key = await getOrCreateKey();
      expect(key.type).toBe("secret");
    });

    it("encryptApiKey reports null (not a success) when key creation fails", async () => {
      vi.spyOn(indexedDB, "open").mockImplementation((() => {
        const req = {} as IDBOpenDBRequest;
        queueMicrotask(() => {
          Object.defineProperty(req, "error", { value: new DOMException("denied", "SecurityError") });
          req.onerror?.(new Event("error"));
        });
        return req;
      }) as typeof indexedDB.open);
      expect(await encryptApiKey("gsk_x")).toBeNull();
    });

    it("concurrent first calls in one tab share one key", async () => {
      const [a, b] = await Promise.all([getOrCreateKey(), getOrCreateKey()]);
      expect(a).toBe(b);
    });
  });

  describe("DF-004: concurrent-recovery branch always settles", () => {
    afterEach(() => vi.restoreAllMocks());

    it("rejects (does not hang) when the add loses a race but the winner key is gone", async () => {
      // Seed a key so store.add() hits a ConstraintError, while every read
      // reports "no key" — as if another tab deleted it between the two steps.
      const db = await new Promise<IDBDatabase>((resolve, reject) => {
        const open = indexedDB.open("deutschflow-vault", 1);
        open.onupgradeneeded = () => open.result.createObjectStore("keys");
        open.onsuccess = () => resolve(open.result);
        open.onerror = () => reject(open.error);
      });
      const seeded = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction("keys", "readwrite");
        tx.objectStore("keys").put(seeded, "deutschflow.api-key");
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
      });
      db.close();

      const realGet = IDBObjectStore.prototype.get;
      vi.spyOn(IDBObjectStore.prototype, "get").mockImplementation(function (this: IDBObjectStore, q: IDBValidKey | IDBKeyRange) {
        const req = realGet.call(this, q);
        Object.defineProperty(req, "result", { get: () => undefined, set: () => {}, configurable: true });
        return req;
      });

      const outcome = await Promise.race([
        getOrCreateKey().then(() => "resolved", () => "rejected"),
        new Promise<string>((r) => setTimeout(() => r("hung"), 1500)),
      ]);
      expect(outcome).toBe("rejected");
    });
  });
});

