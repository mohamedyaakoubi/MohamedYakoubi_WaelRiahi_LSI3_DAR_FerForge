// Live ranking: message parsing, ordering and reconnection rules (no DOM here).
import { withSpace } from "./space";

export type RankingRow = {
  teamId: string;
  name: string;
  averageTenths: number;
  count: number;
};

export type Ranking = {
  seq: number;
  roundId: string;
  maxTenths: number;
  rows: RankingRow[];
};

export type ServerMessage =
  | { kind: "status"; live: boolean }
  | { kind: "ranking"; ranking: Ranking };

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}

function isNum(v: unknown): v is number {
  return typeof v === "number" && Number.isFinite(v);
}

/** Reads a ranking object field by field. Returns null when anything has the wrong shape. */
export function parseRanking(v: unknown): Ranking | null {
  if (!isRecord(v)) return null;
  const { seq, roundId, maxTenths, rows } = v;
  if (!isNum(seq) || typeof roundId !== "string" || !isNum(maxTenths) || !Array.isArray(rows)) {
    return null;
  }
  const out: RankingRow[] = [];
  for (const r of rows) {
    if (!isRecord(r)) return null;
    const { teamId, name, averageTenths, count } = r;
    if (
      typeof teamId !== "string" ||
      typeof name !== "string" ||
      !isNum(averageTenths) ||
      !isNum(count)
    ) {
      return null;
    }
    out.push({ teamId, name, averageTenths, count });
  }
  return { seq, roundId, maxTenths, rows: out };
}

export function parseServerMessage(raw: string): ServerMessage | null {
  let v: unknown;
  try {
    v = JSON.parse(raw);
  } catch {
    return null;
  }
  if (!isRecord(v)) return null;
  if (v["type"] === "status") {
    return typeof v["live"] === "boolean" ? { kind: "status", live: v["live"] } : null;
  }
  if (v["type"] === "ranking") {
    const ranking = parseRanking(v);
    return ranking ? { kind: "ranking", ranking } : null;
  }
  return null;
}

/** Remembers the last seq seen and refuses anything not above it. */
export class RankingGate {
  last = -1;

  accept(seq: number): boolean {
    if (seq <= this.last) return false;
    this.last = seq;
    return true;
  }

  /** The number to send as `after` when connecting. */
  after(): number {
    return this.last < 0 ? 0 : this.last;
  }
}

/** Wait before reconnect: 1 s doubling to 30 s, plus a random part below 1 s. */
export function reconnectDelay(attempt: number, random: number): number {
  const base = Math.min(30000, 1000 * 2 ** Math.min(attempt, 10));
  return base + Math.floor(random * 1000);
}

export function apiUrl(gateway: string, path: string): string {
  return gateway.replace(/\/+$/u, "") + path;
}

export function wsUrl(
  gateway: string,
  location: { protocol: string; host: string },
  after: number,
): string {
  const query = withSpace(`/live?after=${Math.trunc(after)}`);
  if (gateway === "") {
    const scheme = location.protocol === "https:" ? "wss" : "ws";
    return `${scheme}://${location.host}${query}`;
  }
  const u = new URL(gateway);
  const scheme = u.protocol === "https:" ? "wss" : "ws";
  return `${scheme}://${u.host}${u.pathname.replace(/\/+$/u, "")}${query}`;
}

/** Time left in a round, counted on the monotonic clock (performance.now), never the wall clock. */
export class Countdown {
  constructor(
    private readonly remainingMillis: number,
    private readonly startedAt: number,
  ) {}

  remaining(now: number): number {
    return Math.max(0, this.remainingMillis - (now - this.startedAt));
  }
}

export type RankedRow = { rank: number | null; row: RankingRow };

/** Orders by average (high first), equal averages share a rank, teams with no evaluation come last. */
export function rankRows(rows: readonly RankingRow[]): RankedRow[] {
  const scored = rows.filter((r) => r.count > 0);
  const unscored = rows.filter((r) => r.count <= 0);
  const byName = (a: RankingRow, b: RankingRow) => a.name.localeCompare(b.name, "en");
  scored.sort((a, b) => b.averageTenths - a.averageTenths || byName(a, b));
  unscored.sort(byName);
  const out: RankedRow[] = [];
  scored.forEach((row, i) => {
    const prev = scored[i - 1];
    const prevRanked = out[i - 1];
    const rank =
      prev && prevRanked && prev.averageTenths === row.averageTenths ? prevRanked.rank : i + 1;
    out.push({ rank, row });
  });
  for (const row of unscored) out.push({ rank: null, row });
  return out;
}
