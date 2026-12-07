// What the browser keeps (IndexedDB, one small store, ASVS 14.3.3):
//  - "identity": the reviewer's non-extractable key pair, judge id, own team, pinned server key
//  - "pending-key": the key of an enrollment whose answer has not arrived yet
//  - "outbox:<scoreId>": a signed evaluation waiting for its receipt (deleted at the receipt)
//  - "receipt:<scoreId>": the server's receipt, the reviewer's proof
// The enrollment code is never stored.

import type { EvaluationBody } from "./api";
import type { ReviewerKey } from "./keys";

export type Identity = {
  judgeId: string;
  ownTeam: string;
  serverPublicKey: string;
  keyPair: CryptoKeyPair;
  /** The space (tenant) the code belonged to; missing in identities saved before spaces: the main space. */
  spaceId?: string;
};

export type OutboxItem = {
  scoreId: string;
  teamId: string;
  roundId: string;
  body: EvaluationBody;
};

export type ReceiptItem = {
  scoreId: string;
  teamId: string;
  roundId: string;
  position: number;
  recordHash: string;
};

const DB_NAME = "fer-forge";
const STORE = "kv";
const MARKER = "ff-enrolled";

function open(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, 1);
    req.onupgradeneeded = () => {
      req.result.createObjectStore(STORE);
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error("storage unavailable"));
  });
}

async function run<T>(mode: IDBTransactionMode, fn: (s: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const db = await open();
  try {
    return await new Promise<T>((resolve, reject) => {
      const tx = db.transaction(STORE, mode);
      const req = fn(tx.objectStore(STORE));
      tx.oncomplete = () => resolve(req.result);
      tx.onerror = () => reject(tx.error ?? new Error("storage failed"));
      tx.onabort = () => reject(tx.error ?? new Error("storage failed"));
    });
  } finally {
    db.close();
  }
}

export function kvGet<T>(key: string): Promise<T | undefined> {
  return run("readonly", (s) => s.get(key) as IDBRequest<T | undefined>);
}

export async function kvPut(key: string, value: unknown): Promise<void> {
  await run("readwrite", (s) => s.put(value, key));
}

export async function kvDelete(key: string): Promise<void> {
  await run("readwrite", (s) => s.delete(key));
}

export async function kvList<T>(prefix: string): Promise<T[]> {
  const range = IDBKeyRange.bound(prefix, prefix + "￿");
  return run("readonly", (s) => s.getAll(range) as IDBRequest<T[]>);
}

export async function loadIdentity(): Promise<Identity | undefined> {
  return kvGet<Identity>("identity");
}

export const loadPendingKey = () => kvGet<ReviewerKey>("pending-key");
export const savePendingKey = (key: ReviewerKey) => kvPut("pending-key", key);

export async function saveIdentity(id: Identity): Promise<void> {
  await kvPut("identity", id);
  await kvDelete("pending-key");
  try {
    localStorage.setItem(MARKER, id.judgeId);
  } catch {
    // The marker only improves a message; the key itself lives in IndexedDB.
  }
}

/** True when this browser enrolled before (the marker exists) but the key is no longer in storage. */
export function enrolledBefore(): boolean {
  try {
    return localStorage.getItem(MARKER) !== null;
  } catch {
    return false;
  }
}

export const outboxKey = (scoreId: string) => `outbox:${scoreId}`;
export const receiptKey = (scoreId: string) => `receipt:${scoreId}`;
