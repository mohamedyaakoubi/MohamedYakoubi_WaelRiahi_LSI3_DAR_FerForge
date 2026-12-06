// Area A: the live ranking.

import { byId, h, hint, setChildren } from "./dom";
import { ageText, clockText, durationText } from "./format";
import { startLive } from "./live-client";
import { rankRows } from "./live";
import type { Ranking } from "./live";
import { formatAverage } from "./rules";
import type { RoundStore } from "./round";

export function mountRanking(round: RoundStore, onNewRanking: (r: Ranking) => void): () => void {
  const root = byId("ranking-body");

  let ranking: Ranking | null = null;
  let receivedAt = 0; // performance.now() when the ranking on screen arrived
  let wsOpen = false;
  let gatewayLive: boolean | null = null;
  let lostSince: Date | null = null;
  let settled = false; // true once the first connection try has ended, well or badly

  const statusLine = h("p", { class: "live-status", role: "status" });
  const ageLine = h("p", { class: "muted small" });
  const roundLine = h("p", { class: "round-line" });
  const tableBox = h("div", { class: "table-responsive", tabindex: "0", role: "region", "aria-label": "Ranking, scrolls sideways on narrow screens" });
  const live = hint(
    "live",
    "Live means this page is connected and shows each new score within a second or two. If the connection breaks, the page says so and keeps the last ranking it has.",
  );
  const average = hint(
    "the average",
    "The average of the totals this team received in this round, plus the points the organizer fills in (for example, for handing in on time), out of the most a team can get.",
  );

  setChildren(
    root,
    h(
      "div",
      { class: "status-panel" },
      h("div", { class: "status-cell" }, h("div", { class: "status-row" }, statusLine, live.button), ageLine),
      h("div", { class: "status-cell" }, roundLine),
    ),
    live.note,
    tableBox,
    h("p", { class: "muted small average-note" }, "About the average: ", average.button),
    average.note,
  );

  const isLive = () => wsOpen && gatewayLive !== false;

  function renderStatus(): void {
    const ok = isLive();
    if (!ok && lostSince === null) lostSince = new Date();
    if (ok) lostSince = null;
    const text = ok
      ? "Live"
      : settled
        ? `Reconnecting since ${clockText(lostSince ?? new Date())}`
        : "Connecting";
    if (statusLine.textContent !== text) {
      statusLine.textContent = text;
      statusLine.className = ok ? "live-status is-live" : "live-status is-lost";
    }
  }

  function renderAge(): void {
    if (!ranking) {
      ageLine.textContent = isLive() ? "Waiting for the first ranking." : "No ranking received yet.";
      return;
    }
    const age = ageText(performance.now() - receivedAt);
    ageLine.textContent = isLive()
      ? `Last change received ${age} ago.`
      : `The ranking below is ${age} old. It is not being updated until the connection returns.`;
  }

  function renderRound(): void {
    const v = round.view;
    if (!v) {
      roundLine.textContent = round.error ? "The round cannot be read right now." : "";
      return;
    }
    if (v.roundId === "") {
      roundLine.textContent = "No round has been opened yet.";
      return;
    }
    const left = round.remainingMillis();
    roundLine.textContent = v.open
      ? `Round ${v.roundId} is open. Time left: ${durationText(left ?? v.remainingMillis)}.`
      : `Round ${v.roundId} is closed.`;
  }

  function renderTable(): void {
    if (!ranking || ranking.rows.length === 0) {
      setChildren(
        tableBox,
        h("p", { class: "empty" }, "No team to show yet. Teams appear when the first round is set up."),
      );
      return;
    }
    const rows = rankRows(ranking.rows).map(({ rank, row }) =>
      h(
        "tr",
        {},
        h("td", { class: "num" }, rank === null ? "" : String(rank)),
        h("th", { scope: "row", class: "team-name" }, row.name),
        h(
          "td",
          { class: "num nowrap" },
          row.count > 0 ? formatAverage(row.averageTenths, ranking!.maxTenths) : "No score yet",
        ),
        h("td", { class: "num" }, String(row.count)),
      ),
    );
    setChildren(
      tableBox,
      h(
        "table",
        { class: "table ff-table ranking-table" },
        h("caption", { class: "visually-hidden" }, `Ranking, round ${ranking.roundId}`),
        h(
          "thead",
          {},
          h(
            "tr",
            {},
            h("th", { scope: "col", class: "num" }, "Rank"),
            h("th", { scope: "col" }, "Team"),
            h("th", { scope: "col", class: "num" }, "Average"),
            h("th", { scope: "col", class: "num" }, "Evaluations"),
          ),
        ),
        h("tbody", {}, ...rows),
      ),
    );
  }

  startLive({
    onRanking(r) {
      ranking = r;
      receivedAt = performance.now();
      renderTable();
      renderAge();
      onNewRanking(r);
    },
    onGatewayLive(v) {
      gatewayLive = v;
      renderStatus();
      renderAge();
    },
    onConnection(open) {
      wsOpen = open;
      settled = true;
      if (!open) gatewayLive = null;
      renderStatus();
      renderAge();
    },
  });

  renderStatus();
  renderAge();
  renderTable();
  round.onChange(renderRound);
  renderRound();

  // Called every second: the age and the time left move without any request.
  return () => {
    renderAge();
    renderRound();
  };
}
