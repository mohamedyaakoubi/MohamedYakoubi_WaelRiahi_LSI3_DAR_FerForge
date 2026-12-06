import { describe, expect, it } from "vitest";
import {
  charCount,
  checkText,
  commentRequirement,
  formatAverage,
  formatPoints,
  parsePoints,
  sentenceProblem,
  wordCount,
} from "../src/rules";

describe("comment required: mark 0, the full mark, or below half the maximum", () => {
  // [maxTenths, step 5]: every mark on the grid, expected requirement
  const table: [number, number, string | null][] = [
    // max 30 (3 points): half is 15
    [30, 0, "zero"],
    [30, 5, "low"],
    [30, 10, "low"],
    [30, 15, null], // exactly half
    [30, 20, null],
    [30, 25, null],
    [30, 30, "full"],
    // max 50
    [50, 0, "zero"],
    [50, 20, "low"],
    [50, 25, null], // exactly half
    [50, 30, null],
    [50, 45, null],
    [50, 50, "full"],
    // max 20
    [20, 0, "zero"],
    [20, 5, "low"],
    [20, 10, null], // exactly half
    [20, 15, null],
    [20, 20, "full"],
    // max 10 with step 5
    [10, 0, "zero"],
    [10, 5, null], // exactly half
    [10, 10, "full"],
  ];
  for (const [max, mark, expected] of table) {
    it(`max ${max}, mark ${mark} -> ${expected ?? "optional"}`, () => {
      expect(commentRequirement(mark, max, true)).toBe(expected);
    });
  }

  it("just below half is required, at half is not (odd tenths)", () => {
    expect(commentRequirement(14, 30, true)).toBe("low");
    expect(commentRequirement(15, 30, true)).toBeNull();
  });

  it("is never required when the grid does not ask for it", () => {
    expect(commentRequirement(0, 30, false)).toBeNull();
    expect(commentRequirement(30, 30, false)).toBeNull();
  });
});

describe("sentence rules", () => {
  it("counts only words that contain a letter", () => {
    expect(wordCount("good clear work")).toBe(3);
    expect(wordCount("123 456 789")).toBe(0);
    expect(wordCount("  one   two\nthree\t")).toBe(3);
    expect(wordCount("idée intéressante, l'équipe")).toBe(3);
    expect(wordCount("... --- !!!")).toBe(0);
  });

  it("counts characters of the trimmed text by code point", () => {
    expect(charCount("  abc  ")).toBe(3);
    expect(charCount("a👍b")).toBe(3);
  });

  it("required comment: 3 words and 10 characters", () => {
    expect(sentenceProblem("too short", 3, 10)).not.toBeNull(); // 2 words
    expect(sentenceProblem("a b cde", 3, 10)).not.toBeNull(); // 7 chars
    expect(sentenceProblem("ab cd efghij", 3, 10)).toBeNull(); // 3 words, 12 chars
    expect(sentenceProblem("abcd efg hi", 3, 10)).toBeNull(); // 11 chars
    expect(sentenceProblem("12 34 56 78 90", 3, 10)).not.toBeNull(); // no letters
    expect(sentenceProblem("", 3, 10)).not.toBeNull();
  });

  it("final comment part: 4 words and 20 characters", () => {
    expect(sentenceProblem("one two three", 4, 20)).not.toBeNull(); // 3 words
    expect(sentenceProblem("aa bb cc dd", 4, 20)).not.toBeNull(); // 11 chars
    expect(sentenceProblem("one two three four five", 4, 20)).toBeNull();
    expect(sentenceProblem("abcde fghij klmno pqrs", 4, 20)).toBeNull(); // 22 chars
    expect(sentenceProblem("abcde fghij klmn 12", 4, 20)).not.toBeNull(); // "12" has no letter
  });
});

describe("text checks", () => {
  it("accepts ordinary text, accents, emoji and French punctuation", () => {
    expect(checkText("Choix du sujet : idée intéressante 👍", true)).toBeNull();
  });

  it("allows tab and line breaks only where lines are allowed", () => {
    expect(checkText("a\tb\nc\r\nd", true)).toBeNull();
    expect(checkText("a\nb", false)).not.toBeNull();
    expect(checkText("a\rb", false)).not.toBeNull();
    expect(checkText("a\tb", false)).not.toBeNull();
    expect(checkText("a b", false)).toBeNull();
  });

  it("refuses other control characters", () => {
    expect(checkText("a\u0000b", true)).not.toBeNull();
    expect(checkText("a\u0007b", true)).not.toBeNull();
    expect(checkText("a\u001bb", true)).not.toBeNull();
    expect(checkText("a\u007fb", true)).not.toBeNull();
    expect(checkText("a\u0085b", true)).not.toBeNull();
  });

  it("refuses lone surrogates but not a real surrogate pair", () => {
    expect(checkText("a\ud800b", true)).not.toBeNull();
    expect(checkText("a\udc00b", true)).not.toBeNull();
    expect(checkText("ab\ud83d", true)).not.toBeNull();
    expect(checkText("a👍b", true)).toBeNull();
  });
});

describe("marks: points to tenths", () => {
  it("converts points to tenths", () => {
    expect(parsePoints("2.5", 5, 30)).toEqual({ ok: true, tenths: 25 });
    expect(parsePoints("2,5", 5, 30)).toEqual({ ok: true, tenths: 25 });
    expect(parsePoints("0", 5, 30)).toEqual({ ok: true, tenths: 0 });
    expect(parsePoints(" 3 ", 5, 30)).toEqual({ ok: true, tenths: 30 });
    expect(parsePoints("4.5", 5, 50)).toEqual({ ok: true, tenths: 45 });
    expect(parsePoints("5", 5, 50)).toEqual({ ok: true, tenths: 50 });
  });

  it("checks the step", () => {
    expect(parsePoints("2.3", 5, 30).ok).toBe(false);
    expect(parsePoints("0.5", 5, 30).ok).toBe(true);
    expect(parsePoints("1.4", 1, 30).ok).toBe(true);
  });

  it("checks the range", () => {
    expect(parsePoints("3.5", 5, 30).ok).toBe(false);
    expect(parsePoints("-1", 5, 30).ok).toBe(false);
  });

  it("refuses text that is not a number", () => {
    for (const bad of ["", "abc", "2.55", "1e1", "0x10", "2..5", "2.", ".", "+2"]) {
      expect(parsePoints(bad, 5, 30).ok, bad).toBe(false);
    }
  });

  it("formats tenths back to points", () => {
    expect(formatPoints(25)).toBe("2.5");
    expect(formatPoints(30)).toBe("3");
    expect(formatPoints(0)).toBe("0");
  });

  it("formats an average as 'average / maximum'", () => {
    expect(formatAverage(185, 300)).toBe("18.5 / 30");
    expect(formatAverage(180, 300)).toBe("18.0 / 30");
    expect(formatAverage(0, 300)).toBe("0.0 / 30");
  });
});
