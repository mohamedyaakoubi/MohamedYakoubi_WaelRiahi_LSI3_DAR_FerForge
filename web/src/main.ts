import "@tabler/core/dist/css/tabler.min.css";
import "@fontsource/ibm-plex-sans/latin-400.css";
import "@fontsource/ibm-plex-sans/latin-500.css";
import "@fontsource/ibm-plex-sans/latin-600.css";
import "@fontsource/ibm-plex-sans/latin-ext-400.css";
import "@fontsource/ibm-plex-sans/latin-ext-500.css";
import "./styles.css";

import { byId } from "./dom";
import { RoundStore } from "./round";
import { mountThemeSwitch } from "./theme";
import { mountAudit } from "./ui-audit";
import { mountRanking } from "./ui-ranking";
import { mountReview } from "./ui-review";
import { loadIdentity } from "./store";
import { MAIN, setSpace, spaceFromAddress, spaceId } from "./space";

const SECTIONS = ["ranking", "audit", "review"] as const;
type Section = (typeof SECTIONS)[number];

function currentSection(): Section {
  const name = window.location.hash.replace(/^#/u, "");
  return (SECTIONS as readonly string[]).includes(name) ? (name as Section) : "ranking";
}

async function start(): Promise<void> {
  mountThemeSwitch(byId("theme-switch"));

  // The space shown: the one the address names, else the one this browser enrolled in, else main.
  const enrolled = await loadIdentity().catch(() => undefined);
  setSpace(spaceFromAddress(window.location.search) ?? enrolled?.spaceId ?? MAIN);
  if (spaceId() !== MAIN) {
    const line = document.createElement("p");
    line.className = "muted small space-line";
    line.textContent = `Space: ${spaceId()}`;
    byId("main").prepend(line);
  }

  const round = new RoundStore();
  const audit = mountAudit();
  const tickRanking = mountRanking(round, (r) => {
    audit.requestRefresh();
    // a ranking of another round means the organizer opened one: show it now, not at the next poll
    if (round.view && round.view.roundId !== r.roundId) round.refresh().catch(() => undefined);
  });
  round.start(20000);

  const show = () => {
    const now = currentSection();
    for (const s of SECTIONS) {
      byId(`section-${s}`).hidden = s !== now;
      const tab = byId(`tab-${s}`);
      if (s === now) tab.setAttribute("aria-current", "page");
      else tab.removeAttribute("aria-current");
    }
    if (now === "audit") audit.shown();
  };
  window.addEventListener("hashchange", show);
  show();

  // a fault in the review part must not take the ranking and the audit down with it
  const tickReview = await mountReview(round).catch(() => {
    byId("review-body").textContent = "The review form could not start. Reload the page, or try another browser.";
    return () => undefined;
  });
  setInterval(() => {
    tickRanking();
    tickReview();
  }, 1000);
}

start().catch(() => {
  const box = document.getElementById("main");
  if (box) box.textContent = "The page could not start. Reload it, or try another browser.";
});
