import { describe, expect, it } from "vitest";
import cases from "./canonical-cases.json";
import { fromBase64, utf8 } from "../src/canonical";
import type { Grid } from "../src/api";
import { checkForm, commentNeed, evaluationCanonical, feedbackHash, signEvaluation } from "../src/form";
import type { FormInput } from "../src/form";
import { createReviewerKey } from "../src/keys";

const grid: Grid = {
  id: "g",
  title: "t",
  mode: "peer",
  criteria: [
    { id: "subject", label: "Subject", labelFr: "Sujet", maxTenths: 30, stepTenths: 5 },
    { id: "tech-1", label: "Tech", labelFr: "Tech", maxTenths: 50, stepTenths: 5 },
  ],
  bonusItems: [
    { id: "more-technologies", label: "More", labelFr: "Plus" },
    { id: "advanced", label: "Adv", labelFr: "Av" },
  ],
  bonusMaxTenths: 20,
  bonusTenthsPerItem: 10,
  systemLabels: [],
  commentWhenExtreme: true,
  finalCommentRequired: true,
  maxTotalTenths: 300,
};

function input(over: Partial<FormInput> = {}): FormInput {
  return {
    teamId: "team-02",
    marks: new Map([
      ["subject", "2"],
      ["tech-1", "3.5"],
    ]),
    comments: new Map(),
    works: "The live ranking reached every screen at once.",
    improve: "The video could explain the audit tool more slowly.",
    bonusChecked: new Set(),
    bonusText: new Map(),
    ...over,
  };
}
const teams = ["team-01", "team-02", "team-03"];
const fields = (r: ReturnType<typeof checkForm>) => r.problems.map((p) => p.field).sort();

describe("checkForm", () => {
  it("accepts a complete form and converts marks to tenths", () => {
    const r = checkForm(grid, input(), "team-03", teams);
    expect(r.problems).toEqual([]);
    expect(r.marks.get("subject")).toBe(20);
    expect(r.marks.get("tech-1")).toBe(35);
  });

  it("needs a team, and not the reviewer's own", () => {
    expect(fields(checkForm(grid, input({ teamId: "" }), "team-03", teams))).toEqual(["team"]);
    expect(fields(checkForm(grid, input({ teamId: "team-03" }), "team-03", teams))).toEqual(["team"]);
    expect(fields(checkForm(grid, input({ teamId: "nope" }), "team-03", teams))).toEqual(["team"]);
  });

  it("needs a valid mark for every criterion", () => {
    const m = new Map([["subject", "2.3"]]);
    expect(fields(checkForm(grid, input({ marks: m }), "team-03", teams))).toEqual([
      "mark:subject",
      "mark:tech-1",
    ]);
  });

  it("requires a real comment for an extreme mark", () => {
    const zero = input({ marks: new Map([["subject", "0"], ["tech-1", "3.5"]]) });
    expect(fields(checkForm(grid, zero, "team-03", teams))).toEqual(["comment:subject"]);
    const ok = input({
      marks: new Map([["subject", "0"], ["tech-1", "3.5"]]),
      comments: new Map([["subject", "Nothing here matches the subject."]]),
    });
    expect(checkForm(grid, ok, "team-03", teams).problems).toEqual([]);
    const full = input({ marks: new Map([["subject", "3"], ["tech-1", "5"]]) });
    expect(fields(checkForm(grid, full, "team-03", teams))).toEqual([
      "comment:subject",
      "comment:tech-1",
    ]);
    const short = input({
      marks: new Map([["subject", "0"], ["tech-1", "3.5"]]),
      comments: new Map([["subject", "bad"]]),
    });
    expect(fields(checkForm(grid, short, "team-03", teams))).toEqual(["comment:subject"]);
  });

  it("does not require a comment at exactly half", () => {
    const half = input({ marks: new Map([["subject", "1.5"], ["tech-1", "2.5"]]) });
    expect(checkForm(grid, half, "team-03", teams).problems).toEqual([]);
    const below = input({ marks: new Map([["subject", "1"], ["tech-1", "2"]]) });
    expect(fields(checkForm(grid, below, "team-03", teams))).toEqual([
      "comment:subject",
      "comment:tech-1",
    ]);
  });

  it("requires both parts of the final comment", () => {
    expect(fields(checkForm(grid, input({ works: "ok" }), "team-03", teams))).toEqual(["works"]);
    expect(fields(checkForm(grid, input({ improve: "" }), "team-03", teams))).toEqual(["improve"]);
  });

  it("needs a one-line reason of 10 to 200 characters for each ticked bonus box", () => {
    const base = { bonusChecked: new Set(["more-technologies"]) };
    expect(fields(checkForm(grid, input(base), "team-03", teams))).toEqual(["bonus:more-technologies"]);
    const short = input({ ...base, bonusText: new Map([["more-technologies", "too short"]]) });
    expect(fields(checkForm(grid, short, "team-03", teams))).toEqual(["bonus:more-technologies"]);
    const lines = input({ ...base, bonusText: new Map([["more-technologies", "line one\nline two"]]) });
    expect(fields(checkForm(grid, lines, "team-03", teams))).toEqual(["bonus:more-technologies"]);
    const long = input({ ...base, bonusText: new Map([["more-technologies", "x".repeat(201)]]) });
    expect(fields(checkForm(grid, long, "team-03", teams))).toEqual(["bonus:more-technologies"]);
    const ok = input({ ...base, bonusText: new Map([["more-technologies", "Uses RMI, JMS and CORBA together."]]) });
    const r = checkForm(grid, ok, "team-03", teams);
    expect(r.problems).toEqual([]);
    expect(Array.from(r.feedback.bonus.keys())).toEqual(["more-technologies"]);
  });

  it("ignores the reason text of a box that is not ticked", () => {
    const r = checkForm(grid, input({ bonusText: new Map([["advanced", "left over"]]) }), "team-03", teams);
    expect(r.problems).toEqual([]);
    expect(r.feedback.bonus.size).toBe(0);
  });

  it("refuses control characters, lone surrogates and too long comments", () => {
    const bad = input({
      comments: new Map([["subject", "fine words here\u0007"]]),
      works: "The live ranking reached every screen\ud800 at once.",
      improve: "y ".repeat(1100),
    });
    expect(fields(checkForm(grid, bad, "team-03", teams))).toEqual(["comment:subject", "improve", "works"]);
    const long = input({ comments: new Map([["subject", "word ".repeat(201)]]) });
    expect(fields(checkForm(grid, long, "team-03", teams))).toEqual(["comment:subject"]);
  });

  it("keeps only non-empty comments, trimmed", () => {
    const r = checkForm(
      grid,
      input({ comments: new Map([["subject", "  Clear idea overall.  "], ["tech-1", "   "]]) }),
      "team-03",
      teams,
    );
    expect(Array.from(r.feedback.comments.entries())).toEqual([["subject", "Clear idea overall."]]);
  });

  it("final comments are optional when the grid does not ask for them", () => {
    const relaxed: Grid = { ...grid, finalCommentRequired: false, commentWhenExtreme: false };
    const r = checkForm(
      relaxed,
      input({ works: "", improve: "", marks: new Map([["subject", "0"], ["tech-1", "5"]]) }),
      "team-03",
      teams,
    );
    expect(r.problems).toEqual([]);
  });
});

describe("commentNeed", () => {
  it("follows the mark typed so far", () => {
    const c = grid.criteria[0]!;
    expect(commentNeed(grid, c, "0")).toBe("zero");
    expect(commentNeed(grid, c, "3")).toBe("full");
    expect(commentNeed(grid, c, "1")).toBe("low");
    expect(commentNeed(grid, c, "1.5")).toBeNull();
    expect(commentNeed(grid, c, "abc")).toBeNull();
    expect(commentNeed(grid, c, "")).toBeNull();
  });
});

describe("signed evaluation matches the shared canonical cases", () => {
  const fb = {
    comments: new Map([["subject", "The idea goes far beyond the course examples."]]),
    works: "The live ranking reached every screen at once.",
    improve: "The video could explain the audit tool more slowly.",
    bonus: new Map([["more-technologies", "Uses RMI, JMS, CORBA and UDP sockets together."]]),
  };
  const v = cases.evaluation.value;
  const marks = new Map(Object.entries(v.marks));

  it("feedback hash", async () => {
    expect(await feedbackHash(fb)).toBe(cases.feedback.sha256);
  });

  it("canonical bytes of the evaluation", async () => {
    const text = await evaluationCanonical({
      scoreId: v.scoreId,
      roundId: v.roundId,
      teamId: v.teamId,
      judgeId: v.judgeId,
      marks,
      feedback: fb,
      nonce: v.nonce,
    });
    expect(text).toBe(cases.evaluation.canonical);
  });

  it("builds a request body whose signature verifies over those bytes", async () => {
    const { keyPair } = await createReviewerKey();
    const body = await signEvaluation({
      scoreId: v.scoreId,
      roundId: v.roundId,
      teamId: v.teamId,
      judgeId: v.judgeId,
      marks,
      feedback: fb,
      nonce: v.nonce,
      privateKey: keyPair.privateKey,
    });
    expect(Object.keys(body).sort()).toEqual(
      ["feedback", "judgeId", "marks", "nonce", "roundId", "scoreId", "signature", "teamId"],
    );
    expect(body.marks).toEqual({ subject: 25, "tech-1": 45 });
    expect(body.feedback.bonus).toEqual({ "more-technologies": "Uses RMI, JMS, CORBA and UDP sockets together." });
    const ok = await globalThis.crypto.subtle.verify(
      "Ed25519",
      keyPair.publicKey,
      fromBase64(body.signature),
      utf8(cases.evaluation.canonical),
    );
    expect(ok).toBe(true);
  });
});
