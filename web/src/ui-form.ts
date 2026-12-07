// The peer-review form (DOM only). It reads what the reviewer typed and shows the problems
// that form.ts found; it decides nothing itself.

import type { Grid, Team } from "./api";
import { h, hint, icon, setChildren } from "./dom";
import { commentNeed } from "./form";
import type { FormInput, Problem } from "./form";
import { LIMITS, formatPoints, parsePoints, reasonText } from "./rules";

/** Asks the AI whether a comment fits its mark; answers in one plain sentence. Never blocks sending. */
export type CommentChecker = (criterionId: string, markTenths: number, comment: string) => Promise<string>;

const capital = (s: string): string => s.charAt(0).toUpperCase() + s.slice(1);

export type FormHandle = {
  element: HTMLElement;
  read(): FormInput;
  showProblems(problems: Problem[]): void;
  clearProblems(): void;
  reset(): void;
  setBusy(busy: boolean): void;
  /** Marks the teams already evaluated in this round. */
  setSentTeams(ids: ReadonlySet<string>): void;
};

export function buildForm(
  grid: Grid,
  teams: readonly Team[],
  ownTeam: string,
  onSubmit: () => void,
  checkComment?: CommentChecker,
): FormHandle {
  const errors = new Map<string, { box: HTMLElement; control: HTMLElement }>();
  let errorCount = 0;

  function field(
    key: string,
    control: HTMLElement,
    extraDescribedBy = "",
  ): HTMLElement {
    const box = h("p", { class: "field-error", id: `f-err-${++errorCount}`, hidden: true });
    errors.set(key, { box, control });
    control.setAttribute(
      "aria-describedby",
      (extraDescribedBy + " " + box.id).trim(),
    );
    control.addEventListener("input", () => clearField(key));
    control.addEventListener("change", () => clearField(key));
    return box;
  }

  // The line "a comment is required because..." and the error that says the same thing must not
  // both show: while a comment error is on screen the line is hidden, and it returns with the error.
  const refreshers = new Map<string, () => void>();

  function clearField(key: string): void {
    const e = errors.get(key);
    if (!e) return;
    e.box.hidden = true;
    e.box.textContent = "";
    e.control.removeAttribute("aria-invalid");
    refreshers.get(key)?.();
  }

  // ---- team
  const teamSelect = h("select", { class: "form-select", id: "f-team" });
  const teamOptions = new Map<string, HTMLOptionElement>();
  teamSelect.appendChild(h("option", { value: "" }, "Choose a team"));
  for (const t of teams) {
    if (t.id === ownTeam) continue;
    const o = h("option", { value: t.id }, t.name);
    teamOptions.set(t.id, o);
    teamSelect.appendChild(o);
  }
  const teamError = field("team", teamSelect);
  const teamBlock = h(
    "div",
    { class: "form-block" },
    h("label", { for: "f-team", class: "form-label" }, "Team you are evaluating"),
    teamSelect,
    h("p", { class: "muted small" }, "Your own team is not in the list. Each team can be evaluated once per round."),
    teamError,
  );

  // ---- criteria
  const markInputs = new Map<string, HTMLInputElement>();
  const commentAreas = new Map<string, HTMLTextAreaElement>();
  const requirementLines = new Map<string, HTMLElement>();
  const commentLabels = new Map<string, HTMLElement>();

  const criteriaBlocks = grid.criteria.map((c, i) => {
    const markId = `f-mark-${i}`;
    const frId = `f-fr-${i}`;
    const stepId = `f-step-${i}`;
    const comId = `f-com-${i}`;
    const reqId = `f-req-${i}`;

    const mark = h("input", {
      type: "text",
      inputmode: "decimal",
      autocomplete: "off",
      class: "form-control mark-input",
      id: markId,
    });
    markInputs.set(c.id, mark);
    const markError = field(`mark:${c.id}`, mark, `${frId} ${stepId}`);

    const area = h("textarea", { class: "form-control", id: comId, rows: "2" });
    commentAreas.set(c.id, area);
    const comError = field(`comment:${c.id}`, area, reqId);

    const req = h("p", { class: "muted small", id: reqId });
    requirementLines.set(c.id, req);
    const comLabel = h("label", { for: comId, class: "form-label small-label" }, "Comment");
    commentLabels.set(c.id, comLabel);

    const refresh = () => {
      const need = commentNeed(grid, c, mark.value);
      req.textContent = need ? `${capital(reasonText(need))}.` : "";
      req.hidden = !need;
      req.className = "req-on small";
      area.setAttribute("aria-required", need ? "true" : "false");
      comLabel.textContent = need ? "Comment (required)" : "Comment (optional)";
    };
    mark.addEventListener("input", refresh);
    refreshers.set(`comment:${c.id}`, refresh);
    refresh();

    // The AI only advises: its answer is shown under the comment and changes nothing (design F14 a).
    const advice = h("p", { class: "muted small", role: "status" });
    advice.hidden = true;
    let checkRow: HTMLElement | null = null;
    if (checkComment) {
      const checkButton = h("button", { type: "button", class: "btn btn-sm" }, "Check comment");
      checkButton.addEventListener("click", () => {
        const parsed = parsePoints(mark.value, c.stepTenths, c.maxTenths);
        const say = (text: string) => {
          advice.textContent = text;
          advice.hidden = false;
        };
        if (!parsed.ok) {
          say("Type the mark first: the check compares the comment with it.");
          return;
        }
        if (area.value.trim() === "") {
          say("Write the comment first.");
          return;
        }
        checkButton.disabled = true;
        say("Checking...");
        checkComment(c.id, parsed.tenths, area.value)
          .then(say)
          .catch(() => say("The check could not be done now. You can still send the evaluation."))
          .finally(() => {
            checkButton.disabled = false;
          });
      });
      checkRow = h("div", { class: "submit-row" }, checkButton);
    }

    return h(
      "div",
      { class: "criterion" },
      h(
        "label",
        { for: markId, class: "criterion-label" },
        h("span", { class: "criterion-no", "aria-hidden": "true" }, `${i + 1}`),
        c.label,
      ),
      c.labelFr === "" ? null : h("p", { class: "criterion-fr", lang: "fr", id: frId }, c.labelFr),
      h(
        "div",
        { class: "mark-row" },
        mark,
        h(
          "span",
          { class: "muted small", id: stepId },
          `out of ${formatPoints(c.maxTenths)} points, in steps of ${formatPoints(c.stepTenths)}`,
        ),
      ),
      markError,
      comLabel,
      area,
      req,
      comError,
      checkRow,
      advice,
    );
  });

  // ---- bonus
  const bonusBoxes = new Map<string, HTMLInputElement>();
  const bonusTexts = new Map<string, HTMLInputElement>();
  const bonusRows = new Map<string, HTMLElement>();
  const bonusBlocks = grid.bonusItems.map((b, i) => {
    const boxId = `f-bonus-${i}`;
    const txtId = `f-bonus-why-${i}`;
    const box = h("input", { type: "checkbox", class: "form-check-input", id: boxId });
    const why = h("input", {
      type: "text",
      class: "form-control",
      id: txtId,
      autocomplete: "off",
    });
    const whyRow = h(
      "div",
      { class: "bonus-why", hidden: true },
      h("label", { for: txtId, class: "form-label small-label" }, `Why? One line, ${LIMITS.bonusMin} to ${LIMITS.bonusMax} characters`),
      why,
    );
    const err = field(`bonus:${b.id}`, why);
    box.addEventListener("change", () => {
      whyRow.hidden = !box.checked;
      if (!box.checked) clearField(`bonus:${b.id}`);
    });
    bonusBoxes.set(b.id, box);
    bonusTexts.set(b.id, why);
    bonusRows.set(b.id, whyRow);
    return h(
      "div",
      { class: "bonus-item" },
      h(
        "div",
        { class: "form-check" },
        box,
        h("label", { for: boxId, class: "form-check-label" }, b.label),
      ),
      b.labelFr === "" ? null : h("p", { class: "criterion-fr bonus-fr", lang: "fr" }, b.labelFr),
      whyRow,
      err,
    );
  });

  const bonusSection =
    grid.bonusItems.length === 0
      ? null
      : h(
          "fieldset",
          { class: "form-block" },
          h("legend", { class: "block-title" }, "Excellence bonus (optional)"),
          h(
            "p",
            { class: "muted small" },
            `Each box you tick adds ${formatPoints(grid.bonusTenthsPerItem)} point${grid.bonusTenthsPerItem === 10 ? "" : "s"}, at most ${formatPoints(grid.bonusMaxTenths)} in all. A ticked box needs a one-line reason.`,
          ),
          ...bonusBlocks,
        );

  // ---- final comment
  const works = h("textarea", { class: "form-control", id: "f-works", rows: "3" });
  const improve = h("textarea", { class: "form-control", id: "f-improve", rows: "3" });
  const worksError = field("works", works);
  const improveError = field("improve", improve);
  const finalHelp = grid.finalCommentRequired
    ? `Both parts are required: at least ${LIMITS.finalSentence.words} words and ${LIMITS.finalSentence.chars} characters each.`
    : "Both parts are optional.";
  const finalBlock = h(
    "div",
    { class: "form-block" },
    h("h2", { class: "block-title" }, "Final comment"),
    h("p", { class: "muted small" }, finalHelp),
    h("label", { for: "f-works", class: "form-label" }, "What works"),
    works,
    worksError,
    h("label", { for: "f-improve", class: "form-label" }, "What to improve"),
    improve,
    improveError,
  );

  // ---- system items and submit
  const systemNote =
    grid.systemLabels.length === 0
      ? null
      : h(
          "p",
          { class: "muted small" },
          `The organizer fills in, not you: ${grid.systemLabels.join("; ")}.`,
        );
  const summary = h("div", { class: "notice notice-warn", role: "alert", hidden: true });
  const submit = h("button", { type: "submit", class: "btn btn-primary" }, "Sign and send");
  const signHint = hint(
    "signing",
    "Signing means your browser adds a mark made with your private key. The server can check the mark with your public key, so nobody can send a score in your name. The private key never leaves this browser.",
  );

  const element = h(
    "form",
    { class: "review-form", novalidate: true, autocomplete: "off" },
    teamBlock,
    h("div", { class: "criteria" }, ...criteriaBlocks),
    bonusSection,
    finalBlock,
    systemNote,
    summary,
    h("div", { class: "submit-row" }, submit, signHint.button),
    signHint.note,
  );
  element.addEventListener("submit", (ev) => {
    ev.preventDefault();
    onSubmit();
  });

  return {
    element,
    read(): FormInput {
      const marks = new Map<string, string>();
      for (const [id, el] of markInputs) marks.set(id, el.value);
      const comments = new Map<string, string>();
      for (const [id, el] of commentAreas) comments.set(id, el.value);
      const bonusChecked = new Set<string>();
      const bonusText = new Map<string, string>();
      for (const [id, el] of bonusBoxes) {
        if (el.checked) bonusChecked.add(id);
        bonusText.set(id, bonusTexts.get(id)?.value ?? "");
      }
      return {
        teamId: teamSelect.value,
        marks,
        comments,
        works: works.value,
        improve: improve.value,
        bonusChecked,
        bonusText,
      };
    },
    showProblems(problems: Problem[]): void {
      for (const key of errors.keys()) clearField(key);
      let first: HTMLElement | null = null;
      for (const p of problems) {
        const e = errors.get(p.field);
        if (!e) continue;
        e.box.textContent = p.message;
        e.box.hidden = false;
        if (p.field.startsWith("comment:")) {
          const line = requirementLines.get(p.field.slice("comment:".length));
          if (line) line.hidden = true;
        }
        e.control.setAttribute("aria-invalid", "true");
        first = first ?? e.control;
      }
      setChildren(
        summary,
        icon("alert"),
        ` Nothing was sent. ${problems.length} ${problems.length === 1 ? "field needs" : "fields need"} your attention. The cursor is on the first one.`,
      );
      summary.hidden = false;
      first?.focus();
    },
    clearProblems(): void {
      for (const key of errors.keys()) clearField(key);
      summary.hidden = true;
    },
    reset(): void {
      teamSelect.value = "";
      for (const el of markInputs.values()) el.value = "";
      for (const el of commentAreas.values()) el.value = "";
      for (const el of bonusBoxes.values()) el.checked = false;
      for (const el of bonusTexts.values()) el.value = "";
      for (const row of bonusRows.values()) row.hidden = true;
      works.value = "";
      improve.value = "";
      for (const c of grid.criteria) {
        const line = requirementLines.get(c.id);
        if (line) {
          line.textContent = "";
          line.hidden = true;
        }
        const label = commentLabels.get(c.id);
        if (label) label.textContent = "Comment (optional)";
      }
      for (const key of errors.keys()) clearField(key);
      summary.hidden = true;
    },
    setBusy(busy: boolean): void {
      submit.disabled = busy;
      submit.textContent = busy ? "Signing and sending" : "Sign and send";
    },
    setSentTeams(ids: ReadonlySet<string>): void {
      for (const [id, option] of teamOptions) {
        const t = teams.find((x) => x.id === id);
        option.textContent = ids.has(id) ? `${t?.name ?? id} (already sent)` : (t?.name ?? id);
      }
    },
  };
}
