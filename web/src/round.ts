// The current round as the gateway last described it. The time left starts from the
// gateway's number and runs on the browser's monotonic clock (performance.now), never
// on the wall clock: a wrong clock on this computer cannot change the countdown.

import { getRound } from "./api";
import type { RoundView } from "./api";
import { Countdown } from "./live";

type Listener = () => void;

export class RoundStore {
  view: RoundView | null = null;
  error: string | null = null;
  private countdown: Countdown | null = null;
  private readonly listeners = new Set<Listener>();

  onChange(fn: Listener): void {
    this.listeners.add(fn);
  }

  /** Milliseconds left, or null when no round is known. */
  remainingMillis(): number | null {
    return this.countdown ? this.countdown.remaining(performance.now()) : null;
  }

  async refresh(): Promise<RoundView> {
    try {
      const v = await getRound();
      this.view = v;
      this.error = null;
      this.countdown = new Countdown(v.remainingMillis, performance.now());
      return v;
    } catch (e) {
      this.error = e instanceof Error ? e.message : "The round cannot be read.";
      throw e;
    } finally {
      for (const fn of this.listeners) fn();
    }
  }

  start(everyMillis: number): void {
    const poll = () => {
      this.refresh().catch(() => undefined);
    };
    poll();
    setInterval(() => {
      if (document.visibilityState === "visible") poll();
    }, everyMillis);
  }
}
