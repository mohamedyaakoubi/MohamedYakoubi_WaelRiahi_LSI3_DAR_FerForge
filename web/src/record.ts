// Words for the audit status and the public record pages (no DOM).

import type { Anchors, Audit } from "./api";
import { durationText } from "./format";

export function plural(n: number, one: string, many: string): string {
  return n === 1 ? one : many;
}

export function shortHash(hash: string): string {
  return hash.slice(0, 8);
}

export function pageRange(total: number, from: number, size: number): string {
  if (total <= 0) return "No entries yet";
  const last = Math.min(total, from + size);
  return `Entries ${from + 1} to ${last} of ${total}`;
}

/** Epoch milliseconds as a UTC date and time; a small number is shown as time since the start. */
export function formatServerTime(ms: number): string {
  if (ms >= 1e11) {
    return new Date(ms).toISOString().slice(0, 19).replace("T", " ") + " UTC";
  }
  return "+" + durationText(ms).replace(/^(\d+:\d{2})$/u, "0:$1");
}

/** The ledger's word on the record, or null when this event is not anchored. */
export function anchorSentence(a: Anchors): string | null {
  switch (a.state) {
    case "ok": {
      const when = formatServerTime(Math.trunc(Number(a.lastAt.split(".")[0])) * 1000);
      return `${a.checked} ${plural(a.checked, "fingerprint", "fingerprints")} published on the Hedera testnet ${plural(a.checked, "matches", "match")} the record, up to entry ${a.lastPosition} (${when}).`;
    }
    case "problem":
      return "The fingerprints published on the Hedera testnet do not match the record. The record was changed after they were published, or the topic itself is wrong.";
    case "none":
      return "No fingerprint of this record is on the Hedera testnet yet.";
    case "waiting":
      return "The fingerprints on the Hedera testnet are being read.";
    case "unreachable":
      return "The Hedera testnet cannot be read now, so the published fingerprints were not compared.";
    default:
      return null;
  }
}

export type AuditFact = { label: string; text: string };

/** The audit as short rows: what was checked and what the check found. */
export function auditFacts(a: Audit): AuditFact[] {
  const facts: AuditFact[] = [];
  const add = (label: string, text: string) => facts.push({ label, text });
  add("Record", `The record has ${a.records} ${plural(a.records, "entry", "entries")}.`);

  if (a.scores === 0) {
    add("Judge signatures", "No score has been recorded yet.");
  } else if (a.scoresVerified === a.scores) {
    add(
      "Judge signatures",
      a.scores === 1
        ? "The one score carries a valid judge signature."
        : `Every one of the ${a.scores} scores carries a valid judge signature.`,
    );
  } else {
    add(
      "Judge signatures",
      `${a.scoresVerified} of the ${a.scores} ${plural(a.scores, "score", "scores")} carry a valid judge signature. ${a.scores - a.scoresVerified} do not.`,
    );
  }

  if (a.commandsVerified > 0) {
    add(
      "Organizer",
      a.commandsVerified === 1
        ? "1 organizer command carries a valid signature."
        : `${a.commandsVerified} organizer commands carry a valid signature.`,
    );
  }
  if (a.commandsUnsigned > 0) {
    add(
      "Organizer",
      a.commandsUnsigned === 1
        ? "1 organizer action was recorded before the record kept signatures."
        : `${a.commandsUnsigned} organizer actions were recorded before the record kept signatures.`,
    );
  }

  add(
    "Comments",
    `The comments of ${a.commentsMatched} ${plural(a.commentsMatched, "score", "scores")} match the fingerprints in the record.`,
  );

  if (a.problems === 0) {
    add("Problems", "No problem was found.");
  } else {
    const first = a.firstProblemAt >= 0 ? ` The first is at entry ${a.firstProblemAt}.` : "";
    add(
      "Problems",
      `${a.problems} ${plural(a.problems, "problem was", "problems were")} found.${first}`,
    );
  }
  const ledger = anchorSentence(a.anchors);
  if (ledger !== null) add("Hedera testnet", ledger);
  return facts;
}

export function auditSentences(a: Audit): { headline: string; lines: string[] } {
  const ok = a.ok && a.anchors.state !== "problem";
  return {
    headline: ok ? "The record checks out." : "The check found problems.",
    lines: auditFacts(a).map((f) => f.text),
  };
}
