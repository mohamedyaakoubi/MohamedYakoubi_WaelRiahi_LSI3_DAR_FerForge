// The peer-review form: checks the typed values, builds the evaluation and signs it.
// No DOM here. The server checks everything again; these checks only help.

import type { Criterion, EvaluationBody, Grid } from "./api";
import { canonicalJson, sha256Hex, utf8 } from "./canonical";
import type { Json } from "./canonical";
import { signBase64 } from "./keys";
import {
  charCount,
  checkText,
  commentRequirement,
  LIMITS,
  parsePoints,
  reasonText,
  sentenceProblem,
} from "./rules";
import type { CommentReason } from "./rules";

export type FormInput = {
  teamId: string;
  /** Marks as typed, in points. */
  marks: Map<string, string>;
  comments: Map<string, string>;
  works: string;
  improve: string;
  bonusChecked: Set<string>;
  bonusText: Map<string, string>;
};

export type Problem = { field: string; message: string };

export type Feedback = {
  comments: Map<string, string>;
  works: string;
  improve: string;
  bonus: Map<string, string>;
};

export type Checked = {
  problems: Problem[];
  /** Marks in tenths, only for the criteria whose mark is valid. */
  marks: Map<string, number>;
  feedback: Feedback;
};

/** Whether the mark typed so far makes a comment required, and why. */
export function commentNeed(grid: Grid, c: Criterion, markText: string): CommentReason | null {
  const p = parsePoints(markText, c.stepTenths, c.maxTenths);
  return p.ok ? commentRequirement(p.tenths, c.maxTenths, grid.commentWhenExtreme) : null;
}

function lengthProblem(text: string, max: number): string | null {
  return text.length > max ? `This is too long: ${max} characters at most.` : null;
}

export function checkForm(
  grid: Grid,
  input: FormInput,
  ownTeam: string,
  teamIds: readonly string[],
): Checked {
  const problems: Problem[] = [];
  const add = (field: string, message: string) => problems.push({ field, message });
  const marks = new Map<string, number>();
  const comments = new Map<string, string>();
  const bonus = new Map<string, string>();

  if (input.teamId === "") add("team", "Choose the team you are evaluating.");
  else if (input.teamId === ownTeam) add("team", "You cannot evaluate your own team.");
  else if (!teamIds.includes(input.teamId)) add("team", "This team is not in the round.");

  for (const c of grid.criteria) {
    const markText = input.marks.get(c.id) ?? "";
    const parsed = parsePoints(markText, c.stepTenths, c.maxTenths);
    if (parsed.ok) marks.set(c.id, parsed.tenths);
    else add(`mark:${c.id}`, parsed.reason);

    const text = (input.comments.get(c.id) ?? "").trim();
    const need = parsed.ok
      ? commentRequirement(parsed.tenths, c.maxTenths, grid.commentWhenExtreme)
      : null;
    if (text !== "") {
      const bad =
        checkText(text, true) ??
        lengthProblem(text, LIMITS.comment) ??
        (need
          ? sentenceProblem(text, LIMITS.requiredComment.words, LIMITS.requiredComment.chars)
          : null);
      if (bad) add(`comment:${c.id}`, need ? `${capital(reasonText(need))}. ${bad}` : bad);
      else comments.set(c.id, text);
    } else if (need) {
      add(`comment:${c.id}`, `${capital(reasonText(need))}.`);
    }
  }

  const parts: ["works" | "improve", string][] = [
    ["works", input.works.trim()],
    ["improve", input.improve.trim()],
  ];
  const finals = new Map<string, string>();
  for (const [field, text] of parts) {
    finals.set(field, text);
    const bad =
      (text !== "" ? (checkText(text, true) ?? lengthProblem(text, LIMITS.finalPart)) : null) ??
      (grid.finalCommentRequired
        ? sentenceProblem(text, LIMITS.finalSentence.words, LIMITS.finalSentence.chars)
        : null);
    if (bad) add(field, bad);
  }

  for (const item of grid.bonusItems) {
    if (!input.bonusChecked.has(item.id)) continue;
    const text = (input.bonusText.get(item.id) ?? "").trim();
    const bad =
      checkText(text, false) ??
      (charCount(text) < LIMITS.bonusMin
        ? `Give a reason of at least ${LIMITS.bonusMin} characters.`
        : null) ??
      (text.length > LIMITS.bonusMax ? `The reason is at most ${LIMITS.bonusMax} characters.` : null);
    if (bad) add(`bonus:${item.id}`, bad);
    else bonus.set(item.id, text);
  }

  return {
    problems,
    marks,
    feedback: {
      comments,
      works: finals.get("works") ?? "",
      improve: finals.get("improve") ?? "",
      bonus,
    },
  };
}

function capital(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

export function feedbackValue(fb: Feedback): Json {
  return new Map<string, Json>([
    ["comments", fb.comments],
    ["works", fb.works],
    ["improve", fb.improve],
    ["bonus", fb.bonus],
  ]);
}

export async function feedbackHash(fb: Feedback): Promise<string> {
  return sha256Hex(utf8(canonicalJson(feedbackValue(fb))));
}

export type EvaluationParts = {
  scoreId: string;
  roundId: string;
  teamId: string;
  judgeId: string;
  /** Tenths by criterion id. */
  marks: Map<string, number>;
  feedback: Feedback;
  nonce: string;
};

/** The canonical JSON text the reviewer signs. */
export async function evaluationCanonical(p: EvaluationParts): Promise<string> {
  const ticked = Array.from(p.feedback.bonus.keys()).sort();
  return canonicalJson(
    new Map<string, Json>([
      ["scoreId", p.scoreId],
      ["roundId", p.roundId],
      ["teamId", p.teamId],
      ["judgeId", p.judgeId],
      ["marks", p.marks],
      ["bonus", ticked],
      ["feedbackHash", await feedbackHash(p.feedback)],
      ["nonce", p.nonce],
    ]),
  );
}

/** Signs the evaluation and returns the exact body to send (and to keep, if the network fails). */
export async function signEvaluation(
  p: EvaluationParts & { privateKey: CryptoKey },
): Promise<EvaluationBody> {
  const signature = await signBase64(p.privateKey, utf8(await evaluationCanonical(p)));
  return {
    scoreId: p.scoreId,
    roundId: p.roundId,
    teamId: p.teamId,
    judgeId: p.judgeId,
    marks: Object.fromEntries(p.marks),
    feedback: {
      comments: Object.fromEntries(p.feedback.comments),
      works: p.feedback.works,
      improve: p.feedback.improve,
      bonus: Object.fromEntries(p.feedback.bonus),
    },
    nonce: p.nonce,
    signature,
  };
}
