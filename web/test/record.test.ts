import { describe, expect, it } from "vitest";
import type { Audit } from "../src/api";
import { ageText, clockText, durationText } from "../src/format";
import { auditFacts, auditSentences, formatServerTime, pageRange, plural, shortHash } from "../src/record";

const good: Audit = {
  ok: true,
  records: 42,
  head: "a".repeat(64),
  scores: 12,
  scoresVerified: 12,
  commandsVerified: 9,
  commandsUnsigned: 0,
  commentsMatched: 12,
  problems: 0,
  firstProblemAt: -1,
  anchors: { state: "off", topic: "", checked: 0, lastPosition: -1, lastAt: "", problems: 0 },
};

describe("audit sentences", () => {
  it("says everything is in order when it is", () => {
    const s = auditSentences(good);
    expect(s.headline).toBe("The record checks out.");
    expect(s.lines).toContain("The record has 42 entries.");
    expect(s.lines).toContain("Every one of the 12 scores carries a valid judge signature.");
    expect(s.lines).toContain("The comments of 12 scores match the fingerprints in the record.");
    expect(s.lines).toContain("No problem was found.");
  });

  it("names the first problem", () => {
    const s = auditSentences({ ...good, ok: false, scoresVerified: 10, problems: 2, firstProblemAt: 17 });
    expect(s.headline).toBe("The check found problems.");
    expect(s.lines).toContain("10 of the 12 scores carry a valid judge signature. 2 do not.");
    expect(s.lines).toContain("2 problems were found. The first is at entry 17.");
  });

  it("handles an empty record and singular counts", () => {
    const s = auditSentences({ ...good, records: 1, scores: 0, scoresVerified: 0, commentsMatched: 0, commandsVerified: 1 });
    expect(s.lines).toContain("The record has 1 entry.");
    expect(s.lines).toContain("No score has been recorded yet.");
    expect(s.lines).toContain("1 organizer command carries a valid signature.");
  });

  it("mentions unsigned organizer commands", () => {
    const s = auditSentences({ ...good, commandsUnsigned: 3 });
    expect(s.lines).toContain("3 organizer actions were recorded before the record kept signatures.");
  });
});

describe("audit facts", () => {
  it("gives each sentence a short label, in a fixed order", () => {
    const f = auditFacts({
      ...good,
      anchors: { state: "none", topic: "", checked: 0, lastPosition: -1, lastAt: "", problems: 0 },
    });
    expect(f.map((x) => x.label)).toEqual([
      "Record",
      "Judge signatures",
      "Organizer",
      "Comments",
      "Problems",
      "Hedera testnet",
    ]);
    expect(f[0]!.text).toBe("The record has 42 entries.");
  });

  it("leaves out the ledger row when the event is not anchored", () => {
    expect(auditFacts(good).some((x) => x.label === "Hedera testnet")).toBe(false);
  });

  it("keeps the label of both organizer rows", () => {
    const f = auditFacts({ ...good, commandsUnsigned: 3 });
    expect(f.filter((x) => x.label === "Organizer")).toHaveLength(2);
  });
});

describe("small helpers", () => {
  it("plural", () => {
    expect(plural(1, "entry", "entries")).toBe("entry");
    expect(plural(0, "entry", "entries")).toBe("entries");
  });

  it("short fingerprint", () => {
    expect(shortHash("0123456789abcdef")).toBe("01234567");
  });

  it("page range", () => {
    expect(pageRange(42, 0, 20)).toBe("Entries 1 to 20 of 42");
    expect(pageRange(42, 40, 20)).toBe("Entries 41 to 42 of 42");
    expect(pageRange(0, 0, 20)).toBe("No entries yet");
  });

  it("server time: a date for epoch millis, an offset for small numbers", () => {
    expect(formatServerTime(Date.UTC(2026, 11, 6, 14, 3, 11))).toBe("2026-12-06 14:03:11 UTC");
    expect(formatServerTime(3_725_000)).toBe("+1:02:05");
  });

  it("clock, duration and age", () => {
    expect(clockText(new Date(2026, 11, 6, 9, 5, 7))).toBe("09:05:07");
    expect(durationText(125_000)).toBe("2:05");
    expect(durationText(3_725_000)).toBe("1:02:05");
    expect(durationText(86_399_000)).toBe("23:59:59");
    expect(durationText(7 * 86_400_000 - 60_000)).toBe("6 d 23:59");
    expect(durationText(0)).toBe("0:00");
    expect(ageText(12_000)).toBe("12 s");
    expect(ageText(125_000)).toBe("2 min 5 s");
  });
});
