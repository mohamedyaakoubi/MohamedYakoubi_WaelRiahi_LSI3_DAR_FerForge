// Area B: audit status and the public record pages.

import { getAudit, getRecordPage } from "./api";
import type { RecordPage } from "./api";
import { byId, h, hint, icon, setChildren } from "./dom";
import { auditFacts, auditSentences, formatServerTime, pageRange, shortHash } from "./record";

const PAGE_SIZE = 20;
const MIN_GAP_MS = 5000;

export type AuditView = {
  /** Called when a new ranking arrives: refreshes the audit at most every 5 seconds. */
  requestRefresh(): void;
  /** Called when the section is shown. */
  shown(): void;
};

export function mountAudit(): AuditView {
  const root = byId("audit-body");

  const errorBox = h("p", { class: "notice notice-warn", role: "alert", hidden: true });
  const summary = h("div", { class: "audit-summary" });
  const recordHint = hint(
    "the record",
    "The record is the list of everything that happened in the event, in order. Each entry carries the fingerprint of the one before it, so changing an old entry would break every entry after it.",
  );
  const fingerprintHint = hint(
    "a fingerprint",
    "A fingerprint is a SHA-256 hash: 64 characters worked out from the content of an entry. The same content always gives the same fingerprint, and any change gives a different one. The latest one is also published on the Hedera testnet, a public ledger that the organizers cannot edit.",
  );
  const pager = h("div", { class: "pager" });
  const tableBox = h("div", { class: "table-responsive", tabindex: "0", role: "region", "aria-label": "Public record, scrolls sideways on narrow screens" });
  const pageNote = h("p", { class: "muted small" });

  setChildren(
    root,
    errorBox,
    h("p", { class: "term-line" }, "About ", "the record", recordHint.button, " and ", "fingerprints", fingerprintHint.button),
    recordHint.note,
    fingerprintHint.note,
    summary,
    h("h2", { class: "sub-heading" }, "Public record"),
    h(
      "p",
      { class: "muted small" },
      "Every entry of the record, as anyone can read it. Fields that could show who reviewed whom are left out.",
    ),
    pageNote,
    tableBox,
    pager,
  );

  let from = 0;
  let total = 0;
  let lastAuditAt = -Infinity;
  let pending = false;
  let visible = false;
  let auditRecords = -1;

  function showError(message: string | null): void {
    errorBox.hidden = message === null;
    setChildren(errorBox, message === null ? null : icon("alert"), message);
  }

  async function loadAudit(): Promise<void> {
    lastAuditAt = performance.now();
    try {
      const a = await getAudit();
      const s = auditSentences(a);
      const good = a.ok && a.anchors.state !== "problem";
      setChildren(
        summary,
        h(
          "div",
          { class: good ? "audit-panel" : "audit-panel is-bad" },
          h("h2", { class: "audit-headline" }, good ? null : icon("alert"), good ? "" : " ", s.headline),
          h(
            "dl",
            { class: "facts" },
            ...auditFacts(a).map((f, i, all) =>
              h(
                "div",
                { class: "fact" },
                // two rows with one label (organizer) show the label once
                h("dt", {}, i > 0 && all[i - 1]!.label === f.label ? "" : f.label),
                h("dd", {}, f.text),
              ),
            ),
            h(
              "div",
              { class: "fact" },
              h("dt", {}, "Latest fingerprint"),
              h("dd", { class: "fingerprint" }, a.head === "" ? "none yet" : a.head),
            ),
          ),
        ),
      );
      showError(null);
      if (a.records !== auditRecords) {
        auditRecords = a.records;
        if (visible) void loadRecords();
      }
    } catch (e) {
      showError(e instanceof Error ? e.message : "The audit cannot be read.");
    }
  }

  async function loadRecords(): Promise<void> {
    let page: RecordPage;
    try {
      page = await getRecordPage(from, PAGE_SIZE);
    } catch (e) {
      showError(e instanceof Error ? e.message : "The record cannot be read.");
      return;
    }
    total = page.total;
    // Past the end (the record cannot shrink, but be safe): go back to the last page.
    if (page.entries.length === 0 && total > 0 && from >= total) {
      from = Math.max(0, Math.floor((total - 1) / PAGE_SIZE) * PAGE_SIZE);
      return loadRecords();
    }
    renderRecords(page);
  }

  function renderRecords(page: RecordPage): void {
    pageNote.textContent = pageRange(total, from, PAGE_SIZE);
    if (page.entries.length === 0) {
      setChildren(tableBox, h("p", { class: "empty" }, "The record is empty."));
    } else {
      const rows = page.entries.map((e) =>
        h(
          "tr",
          {},
          h("th", { scope: "row", class: "num" }, String(e.position)),
          h("td", { class: "nowrap" }, e.type),
          h("td", { class: "nowrap small" }, formatServerTime(e.serverMillis)),
          h(
            "td",
            {},
            h(
              "details",
              { class: "fp" },
              h("summary", {}, shortHash(e.hash)),
              h("p", { class: "fingerprint" }, "This entry: ", e.hash),
              h("p", { class: "fingerprint" }, "The one before: ", e.prev),
            ),
          ),
          h(
            "td",
            { class: "fields" },
            ...e.fields.map(([k, v]) => h("div", {}, h("span", { class: "field-name" }, k + ": "), v)),
          ),
        ),
      );
      setChildren(
        tableBox,
        h(
          "table",
          { class: "table ff-table record-table" },
          h("caption", { class: "visually-hidden" }, "Public record"),
          h(
            "thead",
            {},
            h(
              "tr",
              {},
              h("th", { scope: "col", class: "num" }, "Position"),
              h("th", { scope: "col" }, "Type"),
              h("th", { scope: "col" }, "Time"),
              h("th", { scope: "col" }, "Fingerprint"),
              h("th", { scope: "col" }, "Content"),
            ),
          ),
          h("tbody", {}, ...rows),
        ),
      );
    }
    renderPager();
  }

  function renderPager(): void {
    const prev = h("button", { type: "button", class: "btn btn-sm" }, "Previous");
    const next = h("button", { type: "button", class: "btn btn-sm" }, "Next");
    const latest = h("button", { type: "button", class: "btn btn-sm" }, "Latest entries");
    prev.disabled = from <= 0;
    next.disabled = from + PAGE_SIZE >= total;
    latest.disabled = from + PAGE_SIZE >= total;
    prev.addEventListener("click", () => {
      from = Math.max(0, from - PAGE_SIZE);
      void loadRecords();
    });
    next.addEventListener("click", () => {
      from += PAGE_SIZE;
      void loadRecords();
    });
    latest.addEventListener("click", () => {
      from = Math.max(0, Math.floor((total - 1) / PAGE_SIZE) * PAGE_SIZE);
      void loadRecords();
    });
    setChildren(pager, prev, next, latest);
  }

  renderPager();
  void loadAudit();

  return {
    requestRefresh() {
      if (pending) return;
      const wait = Math.max(0, MIN_GAP_MS - (performance.now() - lastAuditAt));
      pending = true;
      setTimeout(() => {
        pending = false;
        void loadAudit();
      }, wait);
    },
    shown() {
      visible = true;
      void loadAudit();
      void loadRecords();
    },
  };
}
