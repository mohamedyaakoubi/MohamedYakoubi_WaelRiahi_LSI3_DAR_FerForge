// Calls to the gateway. Every answer is read field by field into a typed value:
// the page never keeps a server object as it came, and sender-keyed data goes into Maps.

import { GATEWAY } from "./config";
import { apiUrl, parseRanking } from "./live";
import type { Ranking } from "./live";
import { withSpace } from "./space";

export class ApiError extends Error {
  /** HTTP status, or 0 when the gateway could not be reached. */
  constructor(
    message: string,
    readonly status: number,
  ) {
    super(message);
  }
}

/**
 * After a failed send, the signed evaluation stays in the browser, unless the gateway said that the
 * request itself is wrong (400, 413, 415): sending the same bytes again could never work.
 */
export function keepsSignedCopy(e: unknown): boolean {
  return !(e instanceof ApiError && [400, 413, 415].includes(e.status));
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}
const str = (v: unknown, d = ""): string => (typeof v === "string" ? v : d);
const num = (v: unknown, d = 0): number => (typeof v === "number" && Number.isFinite(v) ? v : d);
const bool = (v: unknown, d = false): boolean => (typeof v === "boolean" ? v : d);
const list = (v: unknown): unknown[] => (Array.isArray(v) ? v : []);

function stringMap(v: unknown): Map<string, string> {
  const out = new Map<string, string>();
  if (isRecord(v)) {
    for (const [k, val] of Object.entries(v)) if (typeof val === "string") out.set(k, val);
  }
  return out;
}

function numberMap(v: unknown): Map<string, number> {
  const out = new Map<string, number>();
  if (isRecord(v)) {
    for (const [k, val] of Object.entries(v)) {
      if (typeof val === "number" && Number.isFinite(val)) out.set(k, val);
    }
  }
  return out;
}

const NETWORK = "The gateway cannot be reached. Check your connection and try again.";

async function request(method: "GET" | "POST", path: string, body?: unknown): Promise<unknown> {
  let res: Response;
  try {
    res = await fetch(apiUrl(GATEWAY, withSpace(path)), {
      method,
      headers: body === undefined ? {} : { "Content-Type": "application/json" },
      body: body === undefined ? null : JSON.stringify(body),
      cache: "no-store",
      credentials: "omit",
      referrerPolicy: "no-referrer",
      signal: AbortSignal.timeout(15000),
    });
  } catch {
    throw new ApiError(NETWORK, 0);
  }
  let data: unknown = null;
  try {
    data = await res.json();
  } catch {
    data = null;
  }
  if (!res.ok) {
    const text = isRecord(data) && typeof data["error"] === "string" ? data["error"] : "";
    throw new ApiError(
      text !== "" ? text.slice(0, 300) : `The gateway answered with an error (${res.status}).`,
      res.status,
    );
  }
  if (data === null) throw new ApiError("The gateway sent an answer the page cannot read.", res.status);
  return data;
}

// ---------------------------------------------------------------- round

export type Criterion = {
  id: string;
  label: string;
  labelFr: string;
  maxTenths: number;
  stepTenths: number;
};
export type BonusItem = { id: string; label: string; labelFr: string };
export type Grid = {
  id: string;
  title: string;
  mode: string;
  criteria: Criterion[];
  bonusItems: BonusItem[];
  bonusMaxTenths: number;
  bonusTenthsPerItem: number;
  systemLabels: string[];
  commentWhenExtreme: boolean;
  finalCommentRequired: boolean;
  maxTotalTenths: number;
};
export type Team = { id: string; name: string };
export type RoundView = {
  roundId: string;
  open: boolean;
  remainingMillis: number;
  nonce: string;
  serverPublicKey: string;
  teams: Team[];
  grid: Grid | null;
};

function parseGrid(v: unknown): Grid | null {
  if (!isRecord(v) || !Array.isArray(v["criteria"])) return null;
  const criteria: Criterion[] = [];
  for (const c of list(v["criteria"])) {
    if (!isRecord(c) || typeof c["id"] !== "string") continue;
    criteria.push({
      id: c["id"],
      label: str(c["label"], c["id"]),
      labelFr: str(c["labelFr"]),
      maxTenths: num(c["maxTenths"]),
      stepTenths: num(c["stepTenths"], 5),
    });
  }
  const bonusItems: BonusItem[] = [];
  for (const b of list(v["bonusItems"])) {
    if (!isRecord(b) || typeof b["id"] !== "string") continue;
    bonusItems.push({ id: b["id"], label: str(b["label"], b["id"]), labelFr: str(b["labelFr"]) });
  }
  const systemLabels: string[] = [];
  for (const s of list(v["systemItems"])) {
    if (isRecord(s) && typeof s["label"] === "string") systemLabels.push(s["label"]);
  }
  return {
    id: str(v["id"]),
    title: str(v["title"]),
    mode: str(v["mode"]),
    criteria,
    bonusItems,
    bonusMaxTenths: num(v["bonusMaxTenths"]),
    bonusTenthsPerItem: num(v["bonusTenthsPerItem"], 10),
    systemLabels,
    commentWhenExtreme: bool(v["commentWhenExtreme"]),
    finalCommentRequired: bool(v["finalCommentRequired"]),
    maxTotalTenths: num(v["maxTotalTenths"]),
  };
}

export async function getRound(): Promise<RoundView> {
  const v = await request("GET", "/api/round");
  if (!isRecord(v)) throw new ApiError("The round answer is not readable.", 200);
  const teams: Team[] = [];
  for (const t of list(v["teams"])) {
    if (isRecord(t) && typeof t["id"] === "string") {
      teams.push({ id: t["id"], name: str(t["name"], t["id"]) });
    }
  }
  return {
    roundId: str(v["roundId"]),
    open: bool(v["open"]),
    remainingMillis: num(v["remainingMillis"]),
    nonce: str(v["nonce"]),
    serverPublicKey: str(v["serverPublicKey"]),
    teams,
    grid: parseGrid(v["grid"]),
  };
}

// ---------------------------------------------------------------- ranking and audit

/** The last ranking, or null when the gateway has none yet. */
export async function getRanking(): Promise<Ranking | null> {
  const v = await request("GET", "/api/ranking");
  return parseRanking(v);
}

/** What the fingerprints published on the ledger say about the record. */
export type Anchors = {
  state: string;
  topic: string;
  checked: number;
  lastPosition: number;
  lastAt: string;
  problems: number;
};

export type Audit = {
  ok: boolean;
  records: number;
  head: string;
  scores: number;
  scoresVerified: number;
  commandsVerified: number;
  commandsUnsigned: number;
  commentsMatched: number;
  problems: number;
  firstProblemAt: number;
  anchors: Anchors;
};

export async function getAudit(): Promise<Audit> {
  const v = await request("GET", "/api/audit");
  if (!isRecord(v)) throw new ApiError("The audit answer is not readable.", 200);
  const a = isRecord(v["anchors"]) ? v["anchors"] : {};
  return {
    ok: bool(v["ok"]),
    records: num(v["records"]),
    head: str(v["head"]),
    scores: num(v["scores"]),
    scoresVerified: num(v["scoresVerified"]),
    commandsVerified: num(v["commandsVerified"]),
    commandsUnsigned: num(v["commandsUnsigned"]),
    commentsMatched: num(v["commentsMatched"]),
    problems: num(v["problems"]),
    firstProblemAt: num(v["firstProblemAt"], -1),
    anchors: {
      state: str(a["state"], "off"),
      topic: str(a["topic"]),
      checked: num(a["checked"]),
      lastPosition: num(a["lastPosition"], -1),
      lastAt: str(a["lastAt"]),
      problems: num(a["problems"]),
    },
  };
}

export type RecordEntry = {
  position: number;
  type: string;
  serverMillis: number;
  prev: string;
  hash: string;
  /** Field name and its value written as text, in the order the gateway sent them. */
  fields: [string, string][];
};
export type RecordPage = { total: number; from: number; entries: RecordEntry[] };

function fieldText(v: unknown): string {
  if (typeof v === "string") return v;
  if (typeof v === "number" || typeof v === "boolean") return String(v);
  if (v === null || v === undefined) return "";
  return JSON.stringify(v);
}

export async function getRecordPage(from: number, limit: number): Promise<RecordPage> {
  const q = `?from=${Math.max(0, Math.trunc(from))}&limit=${Math.min(100, Math.max(1, Math.trunc(limit)))}`;
  const v = await request("GET", "/api/record" + q);
  if (!isRecord(v)) throw new ApiError("The record answer is not readable.", 200);
  const entries: RecordEntry[] = [];
  for (const e of list(v["entries"])) {
    if (!isRecord(e)) continue;
    const fields: [string, string][] = [];
    if (isRecord(e["fields"])) {
      for (const [k, val] of Object.entries(e["fields"])) fields.push([k, fieldText(val)]);
    }
    entries.push({
      position: num(e["position"]),
      type: str(e["type"]),
      serverMillis: num(e["serverMillis"]),
      prev: str(e["prev"]),
      hash: str(e["hash"]),
      fields,
    });
  }
  return { total: num(v["total"]), from: num(v["from"]), entries };
}

// ---------------------------------------------------------------- peer review

export type EnrollAnswer = {
  accepted: boolean;
  reason: string;
  judgeId: string;
  ownTeam: string;
  serverPublicKey: string;
  /** The space the code belongs to: the page moves there and names it in every later call. */
  spaceId: string;
};

export async function enroll(code: string, publicKey: string): Promise<EnrollAnswer> {
  const v = await request("POST", "/api/enroll", { code, publicKey });
  if (!isRecord(v)) throw new ApiError("The enrollment answer is not readable.", 200);
  return {
    accepted: bool(v["accepted"]),
    reason: str(v["reason"]),
    judgeId: str(v["judgeId"]),
    ownTeam: str(v["ownTeam"]),
    serverPublicKey: str(v["serverPublicKey"]),
    spaceId: str(v["spaceId"]) === "" ? "main" : str(v["spaceId"]),
  };
}

export type EvaluationBody = {
  scoreId: string;
  roundId: string;
  teamId: string;
  judgeId: string;
  marks: Record<string, number>;
  feedback: {
    comments: Record<string, string>;
    works: string;
    improve: string;
    bonus: Record<string, string>;
  };
  nonce: string;
  signature: string;
};

export type Receipt = {
  scoreId: string;
  accepted: boolean;
  reason: string;
  position: number;
  recordHash: string;
  serverSignature: string;
};

export async function postEvaluation(body: EvaluationBody): Promise<Receipt> {
  const v = await request("POST", "/api/evaluations", body);
  if (!isRecord(v)) throw new ApiError("The receipt is not readable.", 200);
  return {
    scoreId: str(v["scoreId"]),
    accepted: bool(v["accepted"]),
    reason: str(v["reason"]),
    position: num(v["position"], -1),
    recordHash: str(v["recordHash"]),
    serverSignature: str(v["serverSignature"]),
  };
}

/** The AI's answer on one comment: still working, ready, off (not set up or busy) or refused. */
export type CheckAnswer = { state: string; consistent: boolean; text: string };

/** A signed comment check, passed by the gateway to the server's AI service (the same as the judge app's). */
export async function postCheckComment(body: {
  judgeId: string;
  requestId: string;
  criterionId: string;
  markTenths: number;
  comment: string;
  nonce: string;
  signature: string;
}): Promise<CheckAnswer> {
  const v = await request("POST", "/api/check-comment", body);
  if (!isRecord(v)) throw new ApiError("The check answer is not readable.", 200);
  return { state: str(v["state"]), consistent: bool(v["consistent"]), text: str(v["text"]) };
}

export async function postChallenge(): Promise<{ challenge: string; validSeconds: number }> {
  const v = await request("POST", "/api/challenge", {});
  if (!isRecord(v) || typeof v["challenge"] !== "string") {
    throw new ApiError("The challenge answer is not readable.", 200);
  }
  return { challenge: v["challenge"], validSeconds: num(v["validSeconds"], 60) };
}

export type FeedbackEvaluation = {
  roundId: string;
  marks: Map<string, number>;
  comments: Map<string, string>;
  works: string;
  improve: string;
  bonus: Map<string, string>;
};
/** A summary of the team's comments in one round, drafted with AI and approved by the organizer. */
export type TeamDigest = { roundId: string; sentences: string[] };
export type TeamFeedback = { teamId: string; evaluations: FeedbackEvaluation[]; digests: TeamDigest[] };

export async function postFeedback(
  judgeId: string,
  challenge: string,
  signature: string,
): Promise<TeamFeedback> {
  const v = await request("POST", "/api/feedback", { judgeId, challenge, signature });
  return parseTeamFeedback(v);
}

/** Reads the gateway's answer; anything of the wrong shape is left out, never shown half read. */
export function parseTeamFeedback(v: unknown): TeamFeedback {
  if (!isRecord(v)) throw new ApiError("The feedback answer is not readable.", 200);
  const evaluations: FeedbackEvaluation[] = [];
  for (const e of list(v["evaluations"])) {
    if (!isRecord(e)) continue;
    evaluations.push({
      roundId: str(e["roundId"]),
      marks: numberMap(e["marks"]),
      comments: stringMap(e["comments"]),
      works: str(e["works"]),
      improve: str(e["improve"]),
      bonus: stringMap(e["bonus"]),
    });
  }
  const digests: TeamDigest[] = [];
  for (const d of list(v["digests"])) {
    if (!isRecord(d)) continue;
    const sentences = list(d["sentences"]).filter((s): s is string => typeof s === "string" && s.trim() !== "");
    if (sentences.length > 0) digests.push({ roundId: str(d["roundId"]), sentences });
  }
  return { teamId: str(v["teamId"]), evaluations, digests };
}
