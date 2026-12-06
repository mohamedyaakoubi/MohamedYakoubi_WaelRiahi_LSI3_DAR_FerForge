import { describe, expect, it } from "vitest";
import {
  apiUrl,
  Countdown,
  parseServerMessage,
  RankingGate,
  rankRows,
  reconnectDelay,
  wsUrl,
} from "../src/live";

const ranking = (seq: number) =>
  JSON.stringify({
    type: "ranking",
    seq,
    roundId: "R1",
    maxTenths: 300,
    rows: [{ teamId: "team-01", name: "Alpha", averageTenths: 185, count: 4 }],
  });

describe("ranking messages", () => {
  it("parses a ranking and a status message", () => {
    const r = parseServerMessage(ranking(3));
    expect(r?.kind).toBe("ranking");
    if (r?.kind === "ranking") {
      expect(r.ranking.seq).toBe(3);
      expect(r.ranking.rows[0]?.name).toBe("Alpha");
    }
    expect(parseServerMessage('{"type":"status","live":false}')).toEqual({
      kind: "status",
      live: false,
    });
  });

  it("ignores malformed or unknown messages", () => {
    expect(parseServerMessage("not json")).toBeNull();
    expect(parseServerMessage('{"type":"other"}')).toBeNull();
    expect(parseServerMessage('{"type":"status","live":"yes"}')).toBeNull();
    expect(parseServerMessage('{"type":"ranking","seq":1}')).toBeNull();
    expect(
      parseServerMessage(
        '{"type":"ranking","seq":1,"roundId":"R1","maxTenths":300,"rows":[{"teamId":1}]}',
      ),
    ).toBeNull();
  });
});

describe("RankingGate", () => {
  it("drops any seq that is not above the last one seen", () => {
    const gate = new RankingGate();
    expect(gate.accept(5)).toBe(true);
    expect(gate.accept(5)).toBe(false);
    expect(gate.accept(4)).toBe(false);
    expect(gate.accept(6)).toBe(true);
    expect(gate.accept(2)).toBe(false);
    expect(gate.last).toBe(6);
  });

  it("starts asking after 0 and then after the last seq", () => {
    const gate = new RankingGate();
    expect(gate.after()).toBe(0);
    gate.accept(0);
    expect(gate.after()).toBe(0);
    gate.accept(9);
    expect(gate.after()).toBe(9);
  });
});

describe("reconnect delay", () => {
  it("doubles from 1 s and stops at 30 s", () => {
    const base = [0, 1, 2, 3, 4, 5, 6, 20].map((n) => reconnectDelay(n, 0));
    expect(base).toEqual([1000, 2000, 4000, 8000, 16000, 30000, 30000, 30000]);
  });

  it("adds a random part below one second", () => {
    expect(reconnectDelay(0, 0.5)).toBe(1500);
    expect(reconnectDelay(10, 0.999)).toBeLessThan(31000);
    expect(reconnectDelay(10, 0.999)).toBeGreaterThanOrEqual(30000);
  });
});

describe("addresses", () => {
  it("uses the page's own origin when the gateway is empty", () => {
    expect(wsUrl("", { protocol: "https:", host: "x.test" }, 4)).toBe("wss://x.test/live?after=4");
    expect(wsUrl("", { protocol: "http:", host: "localhost:8080" }, 0)).toBe(
      "ws://localhost:8080/live?after=0",
    );
    expect(apiUrl("", "/api/round")).toBe("/api/round");
  });

  it("turns a gateway URL into ws or wss", () => {
    expect(wsUrl("https://gw.example.org", { protocol: "https:", host: "p" }, 7)).toBe(
      "wss://gw.example.org/live?after=7",
    );
    expect(wsUrl("http://127.0.0.1:9000/", { protocol: "http:", host: "p" }, 1)).toBe(
      "ws://127.0.0.1:9000/live?after=1",
    );
    expect(apiUrl("https://gw.example.org/", "/api/audit")).toBe("https://gw.example.org/api/audit");
  });
});

describe("countdown", () => {
  it("counts down on the monotonic clock and stops at zero", () => {
    const c = new Countdown(60000, 1000);
    expect(c.remaining(1000)).toBe(60000);
    expect(c.remaining(11000)).toBe(50000);
    expect(c.remaining(100000)).toBe(0);
  });
});

describe("rankRows", () => {
  it("orders by average and gives equal averages the same rank", () => {
    const rows = [
      { teamId: "b", name: "Beta", averageTenths: 200, count: 2 },
      { teamId: "a", name: "Alpha", averageTenths: 250, count: 2 },
      { teamId: "c", name: "Gamma", averageTenths: 200, count: 3 },
      { teamId: "d", name: "Delta", averageTenths: 100, count: 1 },
    ];
    const out = rankRows(rows).map((r) => [r.rank, r.row.name]);
    expect(out).toEqual([
      [1, "Alpha"],
      [2, "Beta"],
      [2, "Gamma"],
      [4, "Delta"],
    ]);
  });

  it("puts teams with no evaluation last, without a rank", () => {
    const rows = [
      { teamId: "a", name: "Alpha", averageTenths: 0, count: 0 },
      { teamId: "b", name: "Beta", averageTenths: 100, count: 1 },
    ];
    const out = rankRows(rows).map((r) => [r.rank, r.row.name]);
    expect(out).toEqual([
      [1, "Beta"],
      [null, "Alpha"],
    ]);
  });
});
