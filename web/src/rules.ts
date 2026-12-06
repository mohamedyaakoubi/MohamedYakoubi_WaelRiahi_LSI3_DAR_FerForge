// Rules the form checks before it signs. The server checks everything again;
// these checks only help the reviewer fix a problem before sending.

export const LIMITS = {
  comment: 1000,
  finalPart: 2000,
  bonusMin: 10,
  bonusMax: 200,
  requiredComment: { words: 3, chars: 10 },
  finalSentence: { words: 4, chars: 20 },
} as const;

export type CommentReason = "zero" | "full" | "low";

/** A comment is required for a mark of 0, the full mark, or below half the maximum. */
export function commentRequirement(
  markTenths: number,
  maxTenths: number,
  enabled: boolean,
): CommentReason | null {
  if (!enabled) return null;
  if (markTenths === 0) return "zero";
  if (markTenths === maxTenths) return "full";
  if (markTenths * 2 < maxTenths) return "low";
  return null;
}

export function reasonText(reason: CommentReason): string {
  switch (reason) {
    case "zero":
      return "a comment is required because the mark is 0";
    case "full":
      return "a comment is required because the mark is the full mark";
    case "low":
      return "a comment is required because the mark is below half of the maximum";
  }
}

/** Words that contain at least one letter. */
export function wordCount(text: string): number {
  let n = 0;
  for (const token of text.split(/\s+/u)) {
    if (/\p{L}/u.test(token)) n++;
  }
  return n;
}

/** Characters of the trimmed text, counted by code point. */
export function charCount(text: string): number {
  return Array.from(text.trim()).length;
}

export function sentenceProblem(text: string, minWords: number, minChars: number): string | null {
  if (wordCount(text) < minWords) {
    return `Write at least ${minWords} words (a word has a letter in it).`;
  }
  if (charCount(text) < minChars) {
    return `Write at least ${minChars} characters.`;
  }
  return null;
}

function hasLoneSurrogate(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0xd800 && c <= 0xdbff) {
      const next = text.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        i++;
        continue;
      }
      return true;
    }
    if (c >= 0xdc00 && c <= 0xdfff) return true;
  }
  return false;
}

/**
 * Returns a reason when the text holds something the server refuses, otherwise null.
 * Tab and line breaks are allowed only when `multiline` is true.
 */
export function checkText(text: string, multiline: boolean): string | null {
  if (hasLoneSurrogate(text)) {
    return "This text has a broken character. Remove it or type it again.";
  }
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    const isTabOrBreak = c === 0x09 || c === 0x0a || c === 0x0d;
    if (isTabOrBreak) {
      if (!multiline) return "This text must be on one line, without a tab.";
      continue;
    }
    if (c < 0x20 || (c >= 0x7f && c <= 0x9f)) {
      return "This text has a hidden control character. Remove it.";
    }
    if (!multiline && (c === 0x2028 || c === 0x2029)) {
      return "This text must be on one line.";
    }
  }
  return null;
}

export type PointsResult = { ok: true; tenths: number } | { ok: false; reason: string };

/** Converts a mark typed in points ("2.5" or "2,5") to tenths (25), and checks range and step. */
export function parsePoints(input: string, stepTenths: number, maxTenths: number): PointsResult {
  const m = /^(\d{1,3})(?:[.,](\d))?$/u.exec(input.trim());
  if (!m) return { ok: false, reason: "Type a number, for example 2.5." };
  const tenths = Number(m[1]) * 10 + (m[2] === undefined ? 0 : Number(m[2]));
  if (tenths > maxTenths) {
    return { ok: false, reason: `The mark is at most ${formatPoints(maxTenths)}.` };
  }
  const step = stepTenths > 0 ? stepTenths : 1;
  if (tenths % step !== 0) {
    return { ok: false, reason: `Marks go in steps of ${formatPoints(step)}.` };
  }
  return { ok: true, tenths };
}

/** 25 -> "2.5", 30 -> "3". */
export function formatPoints(tenths: number): string {
  const whole = Math.trunc(tenths / 10);
  const dec = Math.abs(tenths % 10);
  return dec === 0 ? String(whole) : `${whole}.${dec}`;
}

/** 185, 300 -> "18.5 / 30". */
export function formatAverage(averageTenths: number, maxTenths: number): string {
  const t = Math.round(averageTenths);
  return `${Math.trunc(t / 10)}.${Math.abs(t % 10)} / ${formatPoints(maxTenths)}`;
}
