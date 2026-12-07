// Area C: peer review. Enrollment, the form, signing, the outbox, receipts, and reading
// the comments written about your own team.

import { enroll, keepsSignedCopy, postChallenge, postCheckComment, postEvaluation, postFeedback } from "./api";
import type { Grid, RoundView, TeamFeedback } from "./api";
import { canonicalJson, utf8 } from "./canonical";
import type { Json } from "./canonical";
import { byId, h, hint, icon, setChildren } from "./dom";
import { durationText } from "./format";
import { checkForm, signEvaluation } from "./form";
import { checkSigning, enrollmentKey, signBase64, verifyReceipt } from "./keys";
import type { ReviewerKey, SigningSupport } from "./keys";
import { formatPoints } from "./rules";
import type { RoundStore } from "./round";
import { buildForm } from "./ui-form";
import type { FormHandle } from "./ui-form";
import {
  enrolledBefore,
  kvDelete,
  kvList,
  kvPut,
  loadIdentity,
  loadPendingKey,
  outboxKey,
  receiptKey,
  saveIdentity,
  savePendingKey,
} from "./store";
import type { Identity, OutboxItem, ReceiptItem } from "./store";
import { addressFor, MAIN, spaceId } from "./space";

const KEY_CHANGED =
  "The server's key is not the one you enrolled with. Do not send anything. Tell the organizer.";

export async function mountReview(round: RoundStore): Promise<() => void> {
  const root = byId("review-body");

  let support: SigningSupport = { ok: true };
  let identity: Identity | undefined;
  let storageProblem: string | null = null;
  let keyGone = false;
  let newCode = false; // an enrolled browser asked to enroll again with a new code
  let elsewhere = ""; // the space this browser enrolled in, when the page shows another one
  let busy = false;

  let form: FormHandle | null = null;
  let formKey = "";
  let formRoundId = "";
  let formGridId = "";
  const sentTeams = new Set<string>(); // teams already evaluated in the form's round
  const outboxStatus = new Map<string, string>();

  const supportBox = h("div", {});
  const identityBox = h("div", { class: "review-block" });
  const errorBox = h("p", { class: "notice notice-warn", role: "alert", hidden: true });
  const noteBox = h("p", { class: "notice notice-info", role: "status", hidden: true });
  const outboxBox = h("div", { class: "review-block" });
  const bannerBox = h("p", { class: "round-line" });
  const identityLine = h("p", {});
  const statusPanel = h(
    "div",
    { class: "status-panel review-block", hidden: true },
    h("div", { class: "status-cell" }, identityLine),
    h("div", { class: "status-cell" }, bannerBox),
  );
  const formBox = h("div", {});
  const receiptsBox = h("div", { class: "review-block" });
  const feedbackBox = h("div", { class: "review-block" });

  setChildren(
    root,
    supportBox,
    statusPanel,
    identityBox,
    errorBox,
    noteBox,
    outboxBox,
    formBox,
    receiptsBox,
    feedbackBox,
  );

  // ------------------------------------------------------------ messages

  function showError(text: string | null): void {
    errorBox.hidden = text === null;
    setChildren(errorBox, text === null ? null : icon("alert"), text === null ? null : ` ${text}`);
    if (text !== null) noteBox.hidden = true;
  }

  function showNote(text: string | null): void {
    noteBox.hidden = text === null;
    noteBox.textContent = text ?? "";
    if (text !== null) errorBox.hidden = true;
  }

  const errText = (e: unknown) => (e instanceof Error ? e.message : "Something went wrong.");

  const teamName = (id: string) => round.view?.teams.find((t) => t.id === id)?.name ?? id;

  // ------------------------------------------------------------ support and identity

  function renderSupport(): void {
    if (support.ok) {
      setChildren(supportBox);
      return;
    }
    setChildren(
      supportBox,
      h(
        "div",
        { class: "notice notice-warn" },
        icon("alert"),
        support.reason === "insecure"
          ? " This page can only sign when it is opened over a secure connection (an address that starts with https). The ranking and the audit still work."
          : " This browser cannot sign with Ed25519 keys, so it cannot send a review. Browsers that can: Chrome and Edge 137 or later, Firefox 129 or later, Safari 17 or later, Samsung Internet 30 or later. The ranking and the audit still work.",
      ),
    );
  }

  function renderIdentity(): void {
    statusPanel.hidden = true;
    if (!support.ok) {
      setChildren(identityBox);
      return;
    }
    if (identity && !newCode) {
      // A new event gives new codes: an enrolled browser can take one without clearing anything.
      const again = h("button", { type: "button", class: "btn btn-sm" }, "Use a new code");
      again.addEventListener("click", () => {
        newCode = true;
        renderIdentity();
      });
      setChildren(
        identityBox,
        h("p", { class: "muted small" }, "Got a new code for another event? ", again),
      );
      identityLine.textContent =
        identity.ownTeam === ""
          ? `You are enrolled as reviewer ${identity.judgeId}.`
          : `You are enrolled as reviewer ${identity.judgeId}. Your own team is ${teamName(identity.ownTeam)}, so it is not in the team list.`;
      statusPanel.hidden = false;
      return;
    }
    const codeHint = hint(
      "the one-time code",
      "The organizer gives you one code. It works once. With it, this browser makes a key that only this browser holds, and the server learns the public half so it can check your signatures.",
    );
    const code = h("input", {
      type: "text",
      id: "enroll-code",
      class: "form-control code-input",
      autocomplete: "off",
      autocapitalize: "none",
      spellcheck: "false",
      inputmode: "text",
    });
    const status = h("p", { class: "field-error", role: "alert", hidden: true });
    const button = h("button", { type: "submit", class: "btn btn-primary" }, "Enroll this browser");
    const cancel = h("button", { type: "button", class: "btn" }, "Cancel");
    cancel.addEventListener("click", () => {
      newCode = false;
      renderIdentity();
    });
    const formEl = h(
      "form",
      { class: "enroll-form", novalidate: true, autocomplete: "off" },
      h(
        "div",
        { class: "label-row" },
        h("label", { for: "enroll-code", class: "form-label" }, "One-time code"),
        codeHint.button,
      ),
      codeHint.note,
      h("p", { class: "muted small", id: "enroll-help" }, "24 letters. Dashes and spaces are fine."),
      code,
      status,
      h("div", { class: "submit-row" }, button, identity ? cancel : null),
    );
    code.setAttribute("aria-describedby", "enroll-help");
    formEl.addEventListener("submit", (ev) => {
      ev.preventDefault();
      void doEnroll(code, status, button);
    });
    setChildren(
      identityBox,
      h("h2", { class: "sub-heading" }, "Enroll this browser"),
      storageProblem
        ? h("p", { class: "notice notice-warn" }, icon("alert"), ` ${storageProblem}`)
        : null,
      elsewhere !== ""
        ? h(
            "p",
            { class: "notice" },
            icon("info"),
            " This browser is enrolled in another space. ",
            h("a", { href: addressFor(elsewhere, window.location) }, "Open that space"),
            ", or enter a code for this one below.",
          )
        : null,
      keyGone
        ? h(
            "p",
            { class: "notice notice-warn" },
            icon("alert"),
            " This browser enrolled before, but its key is gone (the stored data was cleared). The old code is already used and cannot be used again. Ask the organizer for a new code, then enter it below.",
          )
        : null,
      formEl,
    );
  }

  async function doEnroll(
    codeInput: HTMLInputElement,
    status: HTMLElement,
    button: HTMLButtonElement,
  ): Promise<void> {
    const say = (t: string | null) => {
      status.hidden = t === null;
      status.textContent = t ?? "";
    };
    say(null);
    const code = codeInput.value.replace(/[\s-]+/gu, "");
    if (!/^[A-Za-z0-9]{24}$/u.test(code)) {
      say("The code has 24 letters. Dashes and spaces are fine. Check what you typed.");
      codeInput.focus();
      return;
    }
    button.disabled = true;
    try {
      let key: ReviewerKey;
      try {
        key = await enrollmentKey(loadPendingKey, savePendingKey);
      } catch {
        say(
          "This browser cannot keep a key (private windows often do this). Your code was not used. Open this page in a normal window.",
        );
        return;
      }
      const { keyPair, publicKey } = key;
      const answer = await enroll(code, publicKey);
      if (!answer.accepted || answer.judgeId === "" || answer.serverPublicKey === "") {
        say(
          `The code was not accepted${answer.reason !== "" ? `: ${answer.reason}` : "."} If you used this code before, ask the organizer for a new one.`,
        );
        return;
      }
      identity = {
        judgeId: answer.judgeId,
        ownTeam: answer.ownTeam,
        serverPublicKey: answer.serverPublicKey,
        keyPair,
        spaceId: answer.spaceId,
      };
      try {
        await saveIdentity(identity);
      } catch {
        storageProblem =
          "This browser could not save the key, so it will be lost when you close the page. Private windows often do this. The code is now used: ask the organizer for a new one if you need to enroll again.";
      }
      keyGone = false;
      newCode = false;
      codeInput.value = "";
      if (answer.spaceId !== spaceId()) {
        // the code belongs to another organizer's space: open the page of that space, on this tab
        window.location.replace(addressFor(answer.spaceId, window.location));
        return;
      }
      showNote(null);
      renderIdentity();
      renderForm();
      renderFeedbackBox();
    } catch (e) {
      say(errText(e));
    } finally {
      button.disabled = false;
    }
  }

  // ------------------------------------------------------------ the form

  function renderBanner(): void {
    const v = round.view;
    if (!identity || !support.ok) {
      bannerBox.textContent = "";
      return;
    }
    if (!v) {
      bannerBox.textContent = round.error ?? "Reading the round.";
      return;
    }
    if (v.roundId === "") {
      bannerBox.textContent = "No round has been opened yet. The form appears when the organizer opens one.";
      return;
    }
    const left = round.remainingMillis();
    bannerBox.textContent = v.open
      ? `Round ${v.roundId} is open. Time left: ${durationText(left ?? v.remainingMillis)}. The server decides if an evaluation is on time.`
      : `Round ${v.roundId} is closed. Evaluations are not accepted now.`;
  }

  async function refreshSentTeams(roundId: string): Promise<void> {
    sentTeams.clear();
    try {
      for (const r of await kvList<ReceiptItem>("receipt:")) {
        if (r.roundId === roundId) sentTeams.add(r.teamId);
      }
    } catch {
      // The list only labels teams; the server refuses a second evaluation anyway.
    }
    form?.setSentTeams(sentTeams);
  }

  function renderForm(): void {
    renderBanner();
    const v = round.view;
    if (!identity || !support.ok || !v || !v.grid || v.grid.criteria.length === 0 || v.roundId === "") {
      if (!form) setChildren(formBox);
      if (form) formBox.hidden = true;
      return;
    }
    const key = `${v.roundId}|${v.grid.id}|${identity.judgeId}`;
    if (key !== formKey || !form) {
      formKey = key;
      formRoundId = v.roundId;
      formGridId = v.grid.id;
      form = buildForm(v.grid, v.teams, identity.ownTeam, () => void submit(), checkComment);
      setChildren(
        formBox,
        h("h2", { class: "sub-heading" }, `Evaluate a team (${v.grid.title || "peer review"})`),
        form.element,
      );
      void refreshSentTeams(v.roundId);
    }
    formBox.hidden = !v.open;
  }

  /**
   * The AI comment check, as in the judge app: the request is signed with this browser's key, the
   * gateway passes it to the server, and the same request is sent again while the AI works.
   */
  async function checkComment(criterionId: string, markTenths: number, comment: string): Promise<string> {
    const v = round.view;
    if (!identity || !v || !v.open) return "Not checked: no round is open.";
    const requestId = crypto.randomUUID();
    const fields = {
      type: "comment-check",
      judgeId: identity.judgeId,
      requestId,
      criterionId,
      markTenths,
      comment,
      nonce: v.nonce,
    };
    const signature = await signBase64(identity.keyPair.privateKey, utf8(canonicalJson(fields)));
    const body = { judgeId: identity.judgeId, requestId, criterionId, markTenths, comment, nonce: v.nonce, signature };
    for (let ask = 0; ask < 130; ask++) { // like the judge app: a little over the server's 120 s limit for the model
      const a = await postCheckComment(body);
      if (a.state === "working") {
        await new Promise((done) => setTimeout(done, 1000));
        continue;
      }
      if (a.state === "ready") {
        return `${a.consistent ? "AI: the comment fits the mark." : "AI: the comment may not fit the mark."} ${a.text}`;
      }
      if (a.state === "refused") return `Not checked: ${a.text}`;
      return `No AI advice: ${a.text}. You can send as usual.`;
    }
    return "No AI advice: no answer in time. You can send as usual.";
  }

  async function submit(): Promise<void> {
    const handle = form;
    const id = identity;
    const view = round.view;
    if (!handle || !id || !view || !view.grid || busy) return;
    showError(null);
    showNote(null);

    const checked = checkForm(
      view.grid,
      handle.read(),
      id.ownTeam,
      view.teams.map((t) => t.id),
    );
    if (checked.problems.length > 0) {
      handle.showProblems(checked.problems);
      return;
    }
    handle.clearProblems();
    const teamId = handle.read().teamId;
    const waiting = await kvList<OutboxItem>("outbox:").catch(() => []);
    if (waiting.some((w) => w.teamId === teamId && w.roundId === formRoundId)) {
      showError(
        'A signed evaluation of this team is already waiting. The server may have received it, so a second one cannot replace it. Use "Send again".',
      );
      return;
    }

    busy = true;
    handle.setBusy(true);
    // The round store tells the form about a new round while it refreshes, so remember
    // now which round this form was written for.
    const writtenFor = { roundId: formRoundId, gridId: formGridId };
    try {
      let fresh: RoundView;
      try {
        fresh = await round.refresh();
      } catch (e) {
        showError(`${errText(e)} Nothing was signed.`);
        return;
      }
      if (fresh.roundId !== writtenFor.roundId || (fresh.grid?.id ?? "") !== writtenFor.gridId) {
        showError("The round changed while you were writing. Nothing was sent. Check the new form.");
        return;
      }
      if (!fresh.open) {
        showError("This round is closed. The server no longer accepts evaluations.");
        return;
      }
      if (fresh.serverPublicKey !== "" && fresh.serverPublicKey !== id.serverPublicKey) {
        showError(KEY_CHANGED);
        return;
      }
      if (fresh.nonce === "") {
        showError("The round has no nonce yet. Try again in a moment.");
        return;
      }
      const body = await signEvaluation({
        scoreId: globalThis.crypto.randomUUID(),
        roundId: fresh.roundId,
        teamId,
        judgeId: id.judgeId,
        marks: checked.marks,
        feedback: checked.feedback,
        nonce: fresh.nonce,
        privateKey: id.keyPair.privateKey,
      });
      const item: OutboxItem = { scoreId: body.scoreId, teamId, roundId: fresh.roundId, body };
      try {
        await kvPut(outboxKey(body.scoreId), item);
      } catch {
        showError(
          "This browser cannot keep a copy while sending, so a network failure could lose your words. Nothing was sent. Copy your comments somewhere safe, then press the button again.",
        );
        return;
      }
      await sendItem(item, handle);
    } catch (e) {
      showError(errText(e));
    } finally {
      busy = false;
      handle.setBusy(false);
    }
  }

  /** Sends a signed evaluation, from the form or from the outbox, and checks the receipt. */
  async function sendItem(item: OutboxItem, handle: FormHandle | null): Promise<void> {
    const id = identity;
    if (!id) return;
    outboxStatus.set(item.scoreId, "Sending");
    await renderOutbox();
    try {
      const receipt = await postEvaluation(item.body);
      if (!receipt.accepted) {
        await kvDelete(outboxKey(item.scoreId)).catch(() => undefined);
        outboxStatus.delete(item.scoreId);
        showError(
          `The server refused this evaluation${receipt.reason !== "" ? `: ${receipt.reason}.` : "."}${handle ? " Your form is kept: change what it says and send again." : ""}`,
        );
        return;
      }
      const verified =
        receipt.scoreId === item.scoreId &&
        receipt.position >= 0 &&
        (await verifyReceipt(
          id.serverPublicKey,
          item.scoreId,
          receipt.position,
          receipt.recordHash,
          receipt.serverSignature,
        ));
      if (!verified) {
        outboxStatus.set(item.scoreId, "Accepted, but the receipt does not verify");
        showError(
          "The server accepted this evaluation, but its receipt does not verify. Do not send it again. Tell the organizer. Your signed evaluation stays saved in this browser.",
        );
        return;
      }
      const saved: ReceiptItem = {
        scoreId: item.scoreId,
        teamId: item.teamId,
        roundId: item.roundId,
        position: receipt.position,
        recordHash: receipt.recordHash,
      };
      await kvPut(receiptKey(item.scoreId), saved).catch(() => undefined);
      await kvDelete(outboxKey(item.scoreId)).catch(() => undefined);
      outboxStatus.delete(item.scoreId);
      if (item.roundId === formRoundId) sentTeams.add(item.teamId);
      form?.setSentTeams(sentTeams);
      handle?.reset();
      showNote(`Received: record entry ${receipt.position}, receipt verified.`);
      await renderReceipts();
    } catch (e) {
      if (keepsSignedCopy(e)) {
        outboxStatus.set(item.scoreId, errText(e));
        showError(
          `${errText(e)} Your signed evaluation is saved in this browser. Use "Send again" below when the network is back. The server counts it once.`,
        );
      } else {
        await kvDelete(outboxKey(item.scoreId)).catch(() => undefined);
        outboxStatus.delete(item.scoreId);
        showError(errText(e));
      }
    } finally {
      await renderOutbox();
    }
  }

  // ------------------------------------------------------------ outbox and receipts

  async function renderOutbox(): Promise<void> {
    let items: OutboxItem[] = [];
    try {
      items = await kvList<OutboxItem>("outbox:");
    } catch {
      items = [];
    }
    if (items.length === 0) {
      setChildren(outboxBox);
      return;
    }
    const rows = items.map((it) => {
      const again = h("button", { type: "button", class: "btn btn-sm" }, "Send again");
      const sending = outboxStatus.get(it.scoreId) === "Sending";
      again.disabled = sending || busy;
      again.addEventListener("click", () => {
        showError(null);
        showNote(null);
        void sendItem(it, null);
      });
      return h(
        "li",
        { class: "outbox-item" },
        h(
          "span",
          {},
          `${teamName(it.teamId)}, round ${it.roundId}: `,
          outboxStatus.get(it.scoreId) ?? "waiting to be sent",
        ),
        again,
      );
    });
    setChildren(
      outboxBox,
      h("h2", { class: "sub-heading" }, "Waiting to send"),
      h(
        "p",
        { class: "muted small" },
        "These evaluations are signed and saved in this browser. Sending one again uses the same signature, and the server counts it once.",
      ),
      h("ul", { class: "plain-list" }, ...rows),
    );
  }

  async function renderReceipts(): Promise<void> {
    let items: ReceiptItem[] = [];
    try {
      items = await kvList<ReceiptItem>("receipt:");
    } catch {
      items = [];
    }
    if (items.length === 0) {
      setChildren(receiptsBox);
      return;
    }
    setChildren(
      receiptsBox,
      h("h2", { class: "sub-heading" }, "Your receipts"),
      h(
        "p",
        { class: "muted small" },
        "Each receipt was signed by the server and checked in this browser. Its words left this browser when it arrived.",
      ),
      h(
        "ul",
        { class: "plain-list" },
        ...items.map((r) =>
          h("li", {}, `${teamName(r.teamId)}, round ${r.roundId}: record entry ${r.position}.`),
        ),
      ),
    );
  }

  // ------------------------------------------------------------ comments about my team

  const feedbackResult = h("div", {});

  function renderFeedbackBox(): void {
    if (!identity || !support.ok) {
      setChildren(feedbackBox);
      return;
    }
    const why = hint(
      "the read check",
      "Comments about your team are shown only to a reviewer of that team, and only after a round is closed. Your browser asks the gateway for a one-time challenge and signs it, which proves the request is yours. The comments have no reviewer names.",
    );
    const button = h("button", { type: "button", class: "btn" }, "Read the comments about my team");
    button.addEventListener("click", () => void readFeedback(button));
    setChildren(
      feedbackBox,
      h("h2", { class: "sub-heading" }, "Comments about your team"),
      h("div", { class: "submit-row" }, button, why.button),
      why.note,
      feedbackResult,
    );
  }

  async function readFeedback(button: HTMLButtonElement): Promise<void> {
    const id = identity;
    if (!id) return;
    showError(null);
    showNote(null);
    button.disabled = true;
    try {
      const ch = await postChallenge();
      const text = canonicalJson(
        new Map<string, Json>([
          ["purpose", "read-feedback"],
          ["judgeId", id.judgeId],
          ["challenge", ch.challenge],
        ]),
      );
      const signature = await signBase64(id.keyPair.privateKey, utf8(text));
      const fb = await postFeedback(id.judgeId, ch.challenge, signature);
      renderFeedbackResult(fb, round.view?.grid ?? null);
    } catch (e) {
      showError(errText(e));
    } finally {
      button.disabled = false;
    }
  }

  function renderFeedbackResult(fb: TeamFeedback, grid: Grid | null): void {
    if (fb.evaluations.length === 0 && fb.digests.length === 0) {
      setChildren(
        feedbackResult,
        h("p", { class: "empty" }, "No comments to show. They appear when a round is closed and a team has been evaluated."),
      );
      return;
    }
    const labelOf = (cid: string) => grid?.criteria.find((c) => c.id === cid);
    const bonusLabel = (bid: string) => grid?.bonusItems.find((b) => b.id === bid)?.label ?? bid;
    const blocks = fb.evaluations.map((ev, i) => {
      const markRows = Array.from(ev.marks.entries()).map(([cid, tenths]) => {
        const c = labelOf(cid);
        const comment = ev.comments.get(cid);
        return h(
          "tr",
          {},
          h("th", { scope: "row" }, c?.label ?? cid),
          h(
            "td",
            { class: "num nowrap" },
            c ? `${formatPoints(tenths)} / ${formatPoints(c.maxTenths)}` : formatPoints(tenths),
          ),
          h("td", { class: "pre-text" }, comment ?? ""),
        );
      });
      return h(
        "section",
        { class: "feedback-eval" },
        h("h3", { class: "eval-title" }, `Evaluation ${i + 1}, round ${ev.roundId}`),
        h(
          "div",
          { class: "table-responsive", tabindex: "0", role: "region", "aria-label": `Evaluation ${i + 1}, scrolls sideways on narrow screens` },
          h(
            "table",
            { class: "table ff-table" },
            h("caption", { class: "visually-hidden" }, `Marks and comments, evaluation ${i + 1}`),
            h(
              "thead",
              {},
              h(
                "tr",
                {},
                h("th", { scope: "col" }, "Criterion"),
                h("th", { scope: "col", class: "num" }, "Mark"),
                h("th", { scope: "col" }, "Comment"),
              ),
            ),
            h("tbody", {}, ...markRows),
          ),
        ),
        h("h4", { class: "mini-heading" }, "What works"),
        h("p", { class: "pre-text" }, ev.works),
        h("h4", { class: "mini-heading" }, "What to improve"),
        h("p", { class: "pre-text" }, ev.improve),
        ev.bonus.size === 0
          ? null
          : h(
              "div",
              {},
              h("h4", { class: "mini-heading" }, "Excellence bonus"),
              ...Array.from(ev.bonus.entries()).map(([bid, why]) =>
                h("p", { class: "pre-text" }, `${bonusLabel(bid)}: ${why}`),
              ),
            ),
      );
    });
    const digests = fb.digests.map((d) =>
      h(
        "section",
        { class: "feedback-eval" },
        h("h3", { class: "eval-title" }, `Summary of your comments, round ${d.roundId}`),
        h(
          "p",
          { class: "text-secondary" },
          "Drafted with AI from the comments below, then checked and approved by the organizer. Each sentence comes from a real comment.",
        ),
        h("ul", {}, ...d.sentences.map((s) => h("li", { class: "pre-text" }, s))),
      ),
    );
    setChildren(feedbackResult, ...digests, ...blocks);
  }

  // ------------------------------------------------------------ start

  support = await checkSigning();
  renderSupport();
  if (support.ok) {
    try {
      identity = await loadIdentity();
    } catch {
      storageProblem =
        "This browser does not let the page keep a key (private windows often do this), so enrolling here will not last. Use a normal window.";
    }
    keyGone = !identity && enrolledBefore();
    if (identity && !identity.keyPair) {
      identity = undefined;
      keyGone = true;
    }
    if (identity && (identity.spaceId ?? MAIN) !== spaceId()) {
      // enrolled in another space: this page belongs to another organizer, so this key does nothing here
      elsewhere = identity.spaceId ?? MAIN;
      identity = undefined;
    }
  }
  renderIdentity();
  renderForm();
  renderFeedbackBox();
  await renderOutbox();
  await renderReceipts();
  let teamsShown = "";
  round.onChange(() => {
    renderForm();
    const teams = (round.view?.teams ?? []).map((t) => `${t.id} ${t.name}`).join("|");
    if (teams !== teamsShown && identity) {
      teamsShown = teams; // ids become names once the round is known
      renderIdentity();
      void renderOutbox();
      void renderReceipts();
    }
  });

  // Called every second: the countdown in the banner moves without any request.
  return () => renderBanner();
}
