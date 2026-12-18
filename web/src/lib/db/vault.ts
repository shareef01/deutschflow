/**
 * API-key vault — the same construction as KeystoreCipher, built on WebCrypto.
 *
 * WHAT THIS PROTECTS, precisely: someone who copies the browser profile's
 * `deutschflow` IndexedDB file without also copying `deutschflow-vault`.
 *
 * WHAT IT DOES NOT PROTECT AGAINST: script running on this origin. `extractable:
 * false` stops `exportKey` returning the raw AES bytes; it does not stop anyone
 * *using* the key, and `settings.getApiKey()` is exactly that call — the app makes
 * it before every request, so the plaintext key is reconstructed in memory
 * routinely and then sent from the browser in an Authorization header. An XSS or a
 * malicious extension reads it trivially.
 *
 * So this is NOT the analogue of a key in secure hardware, and the header here
 * used to say it was. On Android the decrypt is mediated by the OS and the key
 * material never enters the app's process; here it cannot be otherwise, because
 * the browser is the thing making the API call. If that threat model ever needs to
 * change, the answer is a server-side proxy route holding the key in an
 * environment variable — not stronger client-side encryption.
 *
 * Mirrors app/src/main/java/com/aus/deutschflow/data/local/KeystoreCipher.kt in
 * construction: AES/GCM/NoPadding, fresh random IV per encryption, IV prefixed to
 * the ciphertext, no plaintext fallback.
 *
 * Web specifics:
 *   - AES-256-GCM via crypto.subtle.
 *   - The key is generated non-extractable and stored in a dedicated IndexedDB
 *     database, so it is at least not readable as a value from a copied profile.
 *   - A fresh 12-byte IV per encryption, prefixed to the ciphertext, base64.
 *   - If encryption fails, the key is NOT written: there is no plaintext
 *     fallback, and the UI must say so instead of claiming a save that did not
 *     happen (PreferenceManager.saveApiKey returns a Boolean for exactly this).
 *   - Decryption failure is an ordinary outcome, not an error to escalate: the
 *     key is gone and needs entering again, and neither is a crash.
 */

const ALGORITHM = { name: "AES-GCM", length: 256 } as const;
const KEY_USAGES: KeyUsage[] = ["encrypt", "decrypt"];
const KEY_ALIAS = "deutschflow.api-key";

/**
 * Dedicated IndexedDB database. It must NOT be the Dexie "deutschflow" store —
 * a CryptoKey object would not survive Dexie's typed tables, and the key
 * deserves a vault of its own, mirroring the Android Keystore's separation
 * from the Room database.
 */
export const VAULT_DB_NAME = "deutschflow-vault";
const VAULT_STORE = "keys";

const IV_LENGTH = 12;

function openVault(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(VAULT_DB_NAME, 1);
    request.onupgradeneeded = () => {
      if (!request.result.objectStoreNames.contains(VAULT_STORE)) {
        request.result.createObjectStore(VAULT_STORE);
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

async function readKeyFromVault(): Promise<CryptoKey | undefined> {
  const db = await openVault();
  try {
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(VAULT_STORE, "readonly");
      const get = tx.objectStore(VAULT_STORE).get(KEY_ALIAS);
      get.onsuccess = () => resolve(get.result as CryptoKey | undefined);
      get.onerror = () => reject(get.error);
    });
  } finally {
    db.close();
  }
}

/**
 * In-tab memoized promise so concurrent React callers in a single tab don't
 * duplicate CryptoKey generation or IndexedDB transactions.
 */
let inMemoryKeyPromise: Promise<CryptoKey> | null = null;

/** Drops the memoized key, so the next call reads (or recreates) the vault. */
export function forgetVaultKey(): void {
  inMemoryKeyPromise = null;
}

export function resetVaultMemoryCacheForTesting(): void {
  forgetVaultKey();
}

export async function getOrCreateKey(): Promise<CryptoKey> {
  if (inMemoryKeyPromise) return inMemoryKeyPromise;

  inMemoryKeyPromise = (async () => {
    // 1. If key already exists, return it.
    const existing = await readKeyFromVault();
    if (existing) return existing;

    // 2. Generate non-extractable candidate key outside of any IndexedDB transaction.
    const candidate = await crypto.subtle.generateKey(ALGORITHM, false, KEY_USAGES);

    // 3. Atomically attempt to insert the key via store.add() (not put()).
    // If another tab won the race, store.add will fail with a ConstraintError.
    const db = await openVault();
    try {
      return await new Promise<CryptoKey>((resolve, reject) => {
        let resolved = false;
        let hadConstraintError = false;
        const tx = db.transaction(VAULT_STORE, "readwrite");
        const store = tx.objectStore(VAULT_STORE);
        const addReq = store.add(candidate, KEY_ALIAS);

        addReq.onsuccess = () => {
          tx.oncomplete = () => {
            if (!resolved) {
              resolved = true;
              resolve(candidate);
            }
          };
        };

        addReq.onerror = (event) => {
          const err = addReq.error;
          if (err && err.name === "ConstraintError") {
            hadConstraintError = true;
            event.preventDefault();
            if (typeof event.stopPropagation === "function") {
              event.stopPropagation();
            }
            // Another tab won. Read the winning key.
            readKeyFromVault()
              .then((winner) => {
                if (resolved) return;
                resolved = true;
                // The key that beat us can be gone again (device erase in
                // another tab). Settle with an error instead of hanging; the
                // memoized promise is cleared below so a later call retries.
                if (winner) resolve(winner);
                else reject(new Error("Vault key disappeared during concurrent creation"));
              })
              .catch((e) => {
                if (!resolved) {
                  resolved = true;
                  reject(e);
                }
              });
          } else {
            if (!resolved) {
              resolved = true;
              reject(err ?? new Error("Vault transaction failed"));
            }
          }
        };

        tx.onabort = (event) => {
          if (hadConstraintError) {
            if (event && typeof event.preventDefault === "function") {
              event.preventDefault();
            }
            readKeyFromVault()
              .then((winner) => {
                if (winner && !resolved) {
                  resolved = true;
                  resolve(winner);
                } else if (!resolved) {
                  resolved = true;
                  reject(tx.error ?? new Error("Vault transaction aborted without winning key"));
                }
              })
              .catch((e) => {
                if (!resolved) {
                  resolved = true;
                  reject(e);
                }
              });
            return;
          }

          if (!resolved) {
            resolved = true;
            reject(tx.error ?? new Error("Vault transaction aborted"));
          }
        };

        tx.onerror = (event) => {
          if (hadConstraintError) {
            if (event && typeof event.preventDefault === "function") {
              event.preventDefault();
            }
            return;
          }

          if (!resolved) {
            resolved = true;
            reject(tx.error ?? new Error("Vault transaction error"));
          }
        };
      });
    } finally {
      db.close();
    }
  })().catch((err) => {
    inMemoryKeyPromise = null;
    throw err;
  });

  return inMemoryKeyPromise;
}

function base64Encode(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

function base64Decode(value: string): Uint8Array {
  const binary = atob(value);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

/**
 * Encrypts the API key.
 *
 * @returns the ciphertext (`iv || ciphertext`, base64), or null when the value
 * could not be produced — in which case the caller must NOT fall back to
 * storing the plaintext.
 */
export async function encryptApiKey(plainText: string): Promise<string | null> {
  if (!plainText) return null;
  try {
    const key = await getOrCreateKey();
    const iv = crypto.getRandomValues(new Uint8Array(IV_LENGTH));
    const ciphertext = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv },
      key,
      new TextEncoder().encode(plainText)
    );

    const out = new Uint8Array(IV_LENGTH + ciphertext.byteLength);
    out.set(iv, 0);
    out.set(new Uint8Array(ciphertext), IV_LENGTH);
    return base64Encode(out);
  } catch {
    return null;
  }
}

/**
 * Decrypts a stored key.
 *
 * @returns the plaintext, or null when the stored value cannot be read —
 * exactly the KeystoreCipher contract: a restored backup can carry ciphertext
 * whose key never came with it, which means "enter the key again", not a crash.
 */
export async function decryptApiKey(stored: string): Promise<string | null> {
  try {
    const key = await getOrCreateKey();
    const bytes = base64Decode(stored);
    if (bytes.length <= IV_LENGTH) return null;

    const iv = bytes.slice(0, IV_LENGTH);
    const body = bytes.slice(IV_LENGTH);
    const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, key, body);
    return new TextDecoder().decode(plain);
  } catch {
    return null;
  }
}
