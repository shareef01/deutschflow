import { afterEach, describe, expect, it, vi } from "vitest";
import {
  ITERATIONS,
  MAX_ITERATIONS,
  MIN_ITERATIONS,
  decryptBackup,
  encryptBackup,
  fromBase64,
  toBase64,
} from "@/lib/db/backup";

/** Round 2 (DF-008): work-factor bounds and forward/backward compatibility. */
afterEach(() => vi.restoreAllMocks());

describe("encrypted archive KDF work factor", () => {
  it("rejects out-of-range or malformed iteration counts before any key derivation", async () => {
    const env = JSON.parse(await encryptBackup('{"a":1}', "pw"));
    const spy = vi.spyOn(crypto.subtle, "deriveKey");
    for (const bad of [MIN_ITERATIONS - 1, MAX_ITERATIONS + 1, 5_000_000_000, 0, -1, 210000.5, "210000", null, NaN]) {
      await expect(decryptBackup({ ...env, iterations: bad }, "pw")).rejects.toMatchObject({ reason: "invalid" });
    }
    expect(spy).not.toHaveBeenCalled();
  });

  it("writes the documented default and reads it back", async () => {
    const env = JSON.parse(await encryptBackup('{"a":1}', "pw"));
    expect(env.iterations).toBe(ITERATIONS);
    expect(await decryptBackup(env, "pw")).toBe('{"a":1}');
  });

  it("reads an archive written with a higher work factor (600k) and at both bounds", async () => {
    for (const iterations of [MIN_ITERATIONS, 600_000]) {
      const env = JSON.parse(await encryptBackup('{"x":"y"}', "pw"));
      const salt = fromBase64(env.salt);
      const iv = fromBase64(env.iv);
      const base = await crypto.subtle.importKey("raw", new TextEncoder().encode("pw"), "PBKDF2", false, ["deriveKey"]);
      const key = await crypto.subtle.deriveKey(
        { name: "PBKDF2", hash: "SHA-256", salt: salt as BufferSource, iterations },
        base,
        { name: "AES-GCM", length: 256 },
        false,
        ["encrypt"],
      );
      const ct = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv: iv as BufferSource }, key, new TextEncoder().encode('{"x":"y"}')));
      const out = { ...env, iterations, ciphertext: toBase64(ct) };
      expect(await decryptBackup(out, "pw")).toBe('{"x":"y"}');
    }
  });

  it("a wrong passphrase fails without revealing plaintext", async () => {
    const env = JSON.parse(await encryptBackup('{"secret":1}', "right"));
    await expect(decryptBackup(env, "wrong")).rejects.toBeTruthy();
  });
});
