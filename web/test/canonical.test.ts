import { describe, expect, it } from "vitest";
import cases from "./canonical-cases.json";
import { canonicalJson, fromBase64, sha256Hex, toBase64, utf8 } from "../src/canonical";
import type { Json } from "../src/canonical";

describe("canonical JSON matches the shared cases (the Java tests read the same file)", () => {
  for (const c of cases.cases) {
    it(c.name, () => {
      expect(canonicalJson(c.value as unknown as Json)).toBe(c.canonical);
    });
  }

  it("feedback: canonical text and SHA-256", async () => {
    const text = canonicalJson(cases.feedback.value as Json);
    expect(text).toBe(cases.feedback.canonical);
    expect(await sha256Hex(utf8(text))).toBe(cases.feedback.sha256);
  });

  it("evaluation: canonical text", () => {
    expect(canonicalJson(cases.evaluation.value as Json)).toBe(cases.evaluation.canonical);
  });

  it("read-feedback request: canonical text", () => {
    expect(canonicalJson(cases.readFeedback.value as Json)).toBe(cases.readFeedback.canonical);
  });
});

describe("canonical JSON details", () => {
  it("accepts Map input and sorts its keys like an object", () => {
    const m = new Map<string, Json>([
      ["z", 1],
      ["a", new Map<string, Json>([["y", 2], ["x", 3]])],
    ]);
    expect(canonicalJson(m)).toBe('{"a":{"x":3,"y":2},"z":1}');
  });

  it("sorts by UTF-16 code unit order, not by locale", () => {
    expect(canonicalJson({ b: 1, B: 2, a: 3, "é": 4 })).toBe('{"B":2,"a":3,"b":1,"é":4}');
  });

  it("refuses numbers that are not integers", () => {
    expect(() => canonicalJson({ a: 1.5 })).toThrow();
    expect(() => canonicalJson({ a: Number.NaN })).toThrow();
    expect(() => canonicalJson({ a: 2 ** 60 })).toThrow();
  });

  it("keeps a key called __proto__ as plain data", () => {
    const o = JSON.parse('{"__proto__":1,"a":2}') as Json;
    expect(canonicalJson(o)).toBe('{"__proto__":1,"a":2}');
  });
});

describe("base64 and bytes", () => {
  it("round-trips with the standard alphabet and padding", () => {
    const bytes = new Uint8Array([251, 255, 190, 1, 2]);
    const text = toBase64(bytes);
    expect(text).toBe("+/++AQI=");
    expect(Array.from(fromBase64(text))).toEqual(Array.from(bytes));
  });

  it("utf8 encodes accents as two bytes", () => {
    expect(utf8("é").length).toBe(2);
  });
});
