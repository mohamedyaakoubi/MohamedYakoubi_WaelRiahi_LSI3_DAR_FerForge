// The WebSocket to the gateway's /live path, with reconnection (1 s doubling to 30 s plus a
// random part) and catch-up from the last number seen. The ranking arrives whole each time.

import { getRanking } from "./api";
import { GATEWAY } from "./config";
import { parseServerMessage, RankingGate, reconnectDelay, wsUrl } from "./live";
import type { Ranking } from "./live";

export type LiveHandlers = {
  onRanking(r: Ranking): void;
  /** The gateway's own link to the score server. */
  onGatewayLive(live: boolean): void;
  /** This browser's connection to the gateway. */
  onConnection(open: boolean): void;
};

const MAX_MESSAGE = 256 * 1024;

export function startLive(handlers: LiveHandlers): void {
  const gate = new RankingGate();
  let attempt = 0;

  const offer = (r: Ranking) => {
    if (gate.accept(r.seq)) handlers.onRanking(r);
  };

  // The first picture, without waiting for the WebSocket.
  getRanking()
    .then((r) => {
      if (r) offer(r);
    })
    .catch(() => undefined);

  const connect = () => {
    let ws: WebSocket;
    try {
      ws = new WebSocket(wsUrl(GATEWAY, window.location, gate.after()));
    } catch {
      handlers.onConnection(false);
      setTimeout(connect, reconnectDelay(attempt++, Math.random()));
      return;
    }
    ws.onopen = () => handlers.onConnection(true);
    ws.onmessage = (ev: MessageEvent) => {
      if (typeof ev.data !== "string" || ev.data.length > MAX_MESSAGE) return;
      attempt = 0;
      const m = parseServerMessage(ev.data);
      if (!m) return;
      if (m.kind === "status") handlers.onGatewayLive(m.live);
      else offer(m.ranking);
    };
    ws.onclose = () => {
      handlers.onConnection(false);
      setTimeout(connect, reconnectDelay(attempt++, Math.random()));
    };
    ws.onerror = () => {
      // onclose follows and schedules the next try.
    };
  };
  connect();
}
