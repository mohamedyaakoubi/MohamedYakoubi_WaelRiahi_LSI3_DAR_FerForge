// Reviewer keys and signatures with WebCrypto Ed25519. Keys are created non-extractable:
// the page can sign with the private key but nothing can read it out.

import { fromBase64, toBase64 } from "./canonical";

export type SigningSupport = { ok: true } | { ok: false; reason: "insecure" | "no-ed25519" };

export async function checkSigning(): Promise<SigningSupport> {
  const subtle = globalThis.crypto?.subtle;
  if (!subtle) return { ok: false, reason: "insecure" };
  try {
    await subtle.generateKey({ name: "Ed25519" }, false, ["sign", "verify"]);
    return { ok: true };
  } catch {
    return { ok: false, reason: "no-ed25519" };
  }
}

export type ReviewerKey = { keyPair: CryptoKeyPair; publicKey: string };

export async function createReviewerKey(): Promise<ReviewerKey> {
  const keyPair = (await globalThis.crypto.subtle.generateKey({ name: "Ed25519" }, false, [
    "sign",
    "verify",
  ])) as CryptoKeyPair;
  const spki = new Uint8Array(await globalThis.crypto.subtle.exportKey("spki", keyPair.publicKey));
  return { keyPair, publicKey: toBase64(spki) };
}

/**
 * The key for an enrollment: the one kept from an earlier try, or a new one, kept before the code
 * is sent. If the answer is lost, the same code with the same key gets the same answer from the
 * server; a new key would be refused and the reviewer locked out by their own code.
 */
export async function enrollmentKey(
  load: () => Promise<ReviewerKey | undefined>,
  save: (key: ReviewerKey) => Promise<void>,
): Promise<ReviewerKey> {
  const kept = await load();
  if (kept) return kept;
  const key = await createReviewerKey();
  await save(key);
  return key;
}

export async function signBase64(
  privateKey: CryptoKey,
  bytes: Uint8Array<ArrayBuffer>,
): Promise<string> {
  const sig = await globalThis.crypto.subtle.sign({ name: "Ed25519" }, privateKey, bytes);
  return toBase64(new Uint8Array(sig));
}

/** The text the server signs in a receipt. */
export function receiptText(scoreId: string, position: number, recordHash: string): string {
  return `${scoreId}|${position}|${recordHash}`;
}

/** True only when the pinned server key signed exactly this receipt. Never throws. */
export async function verifyReceipt(
  serverPublicKeyB64: string,
  scoreId: string,
  position: number,
  recordHash: string,
  signatureB64: string,
): Promise<boolean> {
  try {
    const key = await globalThis.crypto.subtle.importKey(
      "spki",
      fromBase64(serverPublicKeyB64),
      { name: "Ed25519" },
      false,
      ["verify"],
    );
    const data = new TextEncoder().encode(receiptText(scoreId, position, recordHash));
    return await globalThis.crypto.subtle.verify(
      { name: "Ed25519" },
      key,
      fromBase64(signatureB64),
      data,
    );
  } catch {
    return false;
  }
}
