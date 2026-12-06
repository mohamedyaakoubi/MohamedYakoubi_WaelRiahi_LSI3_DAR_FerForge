import { describe, expect, it } from "vitest";
import { ApiError, keepsSignedCopy } from "../src/api";
import { enrollmentKey } from "../src/keys";
import type { ReviewerKey } from "../src/keys";
import { anchorSentence } from "../src/record";

describe("the key of an enrollment", () => {
  it("is kept before the code is sent, and the next try uses the same one", async () => {
    let stored: ReviewerKey | undefined;
    const load = async () => stored;
    const save = async (k: ReviewerKey) => {
      stored = k;
    };
    const first = await enrollmentKey(load, save);
    expect(stored).toBe(first);
    // the answer was lost: the server gives the same answer only for the same code and key
    expect((await enrollmentKey(load, save)).publicKey).toBe(first.publicKey);
  });

  it("is refused when the browser cannot keep it, so the one-time code is not wasted", async () => {
    const save = async () => {
      throw new Error("no storage");
    };
    await expect(enrollmentKey(async () => undefined, save)).rejects.toThrow("no storage");
  });
});

describe("a signed evaluation whose sending failed", () => {
  it("is kept unless the gateway says the request itself is wrong", () => {
    for (const status of [0, 403, 404, 429, 500, 502, 503, 504]) {
      expect(keepsSignedCopy(new ApiError("x", status)), String(status)).toBe(true);
    }
    for (const status of [400, 413, 415]) {
      expect(keepsSignedCopy(new ApiError("x", status)), String(status)).toBe(false);
    }
    expect(keepsSignedCopy(new Error("unexpected"))).toBe(true);
  });
});

describe("the ledger sentence", () => {
  const ok = { state: "ok", topic: "0.0.7", checked: 3, lastPosition: 41, lastAt: "1796000000.123456789", problems: 0 };

  it("says up to which entry the record is anchored, and when", () => {
    expect(anchorSentence(ok)).toBe(
      "3 fingerprints published on the Hedera testnet match the record, up to entry 41 (2026-11-30 00:53:20 UTC).",
    );
    expect(anchorSentence({ ...ok, checked: 1 })).toContain("1 fingerprint published on the Hedera testnet matches the record");
  });

  it("never sounds fine when it is not", () => {
    expect(anchorSentence({ ...ok, state: "problem", problems: 1 })).toBe(
      "The fingerprints published on the Hedera testnet do not match the record. The record was changed after they were published, or the topic itself is wrong.",
    );
    expect(anchorSentence({ ...ok, state: "unreachable" })).toContain("cannot be read now");
    expect(anchorSentence({ ...ok, state: "none" })).toContain("No fingerprint");
    expect(anchorSentence({ ...ok, state: "waiting" })).toContain("being read");
    expect(anchorSentence({ ...ok, state: "off" })).toBeNull();
    expect(anchorSentence({ ...ok, state: "something new" })).toBeNull();
  });
});
