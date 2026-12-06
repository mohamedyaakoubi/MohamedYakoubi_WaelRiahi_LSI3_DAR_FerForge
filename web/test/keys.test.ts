import { describe, expect, it } from "vitest";
import { fromBase64, toBase64, utf8 } from "../src/canonical";
import {
  checkSigning,
  createReviewerKey,
  receiptText,
  signBase64,
  verifyReceipt,
} from "../src/keys";

describe("receipt bytes", () => {
  it("is scoreId|position|recordHash as UTF-8 text", () => {
    expect(receiptText("5f0c1d2e-aaaa", 17, "ab12")).toBe("5f0c1d2e-aaaa|17|ab12");
  });
});

describe("Ed25519 in this runtime", () => {
  it("is available", async () => {
    expect(await checkSigning()).toEqual({ ok: true });
  });

  it("makes a non-extractable reviewer key whose public part is a base64 SPKI", async () => {
    const { keyPair, publicKey } = await createReviewerKey();
    expect(keyPair.privateKey.extractable).toBe(false);
    const spki = fromBase64(publicKey);
    expect(spki.length).toBe(44); // 12 bytes of header + 32 bytes of key
    expect(toBase64(spki)).toBe(publicKey);
    await expect(globalThis.crypto.subtle.exportKey("pkcs8", keyPair.privateKey)).rejects.toThrow();
  });

  it("signs bytes that the public key verifies, signature is 64 bytes", async () => {
    const { keyPair } = await createReviewerKey();
    const bytes = utf8('{"a":1}');
    const sig = await signBase64(keyPair.privateKey, bytes);
    expect(fromBase64(sig).length).toBe(64);
    const ok = await globalThis.crypto.subtle.verify(
      "Ed25519",
      keyPair.publicKey,
      fromBase64(sig),
      bytes,
    );
    expect(ok).toBe(true);
  });
});

describe("receipt verification", () => {
  async function serverPair() {
    const pair = await globalThis.crypto.subtle.generateKey({ name: "Ed25519" }, true, [
      "sign",
      "verify",
    ]);
    const spki = new Uint8Array(await globalThis.crypto.subtle.exportKey("spki", pair.publicKey));
    return { pair, spkiB64: toBase64(spki) };
  }

  it("accepts the server's signature over scoreId|position|recordHash", async () => {
    const { pair, spkiB64 } = await serverPair();
    const sig = await signBase64(pair.privateKey, utf8(receiptText("s-1", 9, "ff00")));
    expect(await verifyReceipt(spkiB64, "s-1", 9, "ff00", sig)).toBe(true);
  });

  it("refuses a changed position, hash, score id or another key", async () => {
    const { pair, spkiB64 } = await serverPair();
    const other = await serverPair();
    const sig = await signBase64(pair.privateKey, utf8(receiptText("s-1", 9, "ff00")));
    expect(await verifyReceipt(spkiB64, "s-1", 10, "ff00", sig)).toBe(false);
    expect(await verifyReceipt(spkiB64, "s-1", 9, "ff01", sig)).toBe(false);
    expect(await verifyReceipt(spkiB64, "s-2", 9, "ff00", sig)).toBe(false);
    expect(await verifyReceipt(other.spkiB64, "s-1", 9, "ff00", sig)).toBe(false);
  });

  it("returns false, not an exception, for garbage input", async () => {
    const { spkiB64 } = await serverPair();
    expect(await verifyReceipt(spkiB64, "s-1", 9, "ff00", "not base64 !!")).toBe(false);
    expect(await verifyReceipt("AAAA", "s-1", 9, "ff00", "AAAA")).toBe(false);
  });
});
