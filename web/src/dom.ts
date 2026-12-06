// Small helpers to build the page. Every value from the server or the reviewer goes in as
// text (createTextNode through replaceChildren, setAttribute), never as HTML.

export type Child = Node | string | number | null | undefined | false;
export type Attrs = Record<string, string | boolean | undefined>;

export function h<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  attrs: Attrs = {},
  ...children: Child[]
): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === false) continue;
    el.setAttribute(k, v === true ? "" : v);
  }
  setChildren(el, ...children);
  return el;
}

export function setChildren(el: Element, ...children: Child[]): void {
  const nodes: (Node | string)[] = [];
  for (const c of children) {
    if (c === null || c === undefined || c === false) continue;
    nodes.push(typeof c === "number" ? String(c) : c);
  }
  el.replaceChildren(...nodes);
}

export function byId<T extends HTMLElement = HTMLElement>(id: string): T {
  const el = document.getElementById(id);
  if (!el) throw new Error(`missing element #${id}`);
  return el as T;
}

// ------------------------------------------------------------------ icons
// Two icons from Tabler Icons 3.55.0 (MIT, outline set, stroke width 2), copied as path data.

const ICONS = {
  info: [
    "M3 12a9 9 0 1 0 18 0a9 9 0 0 0 -18 0",
    "M12 9h.01",
    "M11 12h1v4h1",
  ],
  alert: [
    "M12 9v4",
    "M10.363 3.591l-8.106 13.534a1.914 1.914 0 0 0 1.636 2.871h16.214a1.914 1.914 0 0 0 1.636 -2.87l-8.106 -13.536a1.914 1.914 0 0 0 -3.274 0",
    "M12 16h.01",
  ],
} as const;

export function icon(name: keyof typeof ICONS): SVGSVGElement {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "2");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("focusable", "false");
  svg.setAttribute("class", "icon");
  for (const d of ICONS[name]) {
    const p = document.createElementNS(ns, "path");
    p.setAttribute("d", d);
    svg.appendChild(p);
  }
  return svg;
}

// ------------------------------------------------------------------ hints

let hintCounter = 0;

/**
 * A small (i) button that opens one short explanation beside the term it stands next to.
 * Returns the button and the text; the caller places both (button right after the term).
 */
export function hint(term: string, text: string): { button: HTMLButtonElement; note: HTMLElement } {
  const id = `hint-${++hintCounter}`;
  const note = h("p", { class: "hint-note", id, hidden: true }, text);
  const button = h("button", {
    type: "button",
    class: "hint-button",
    "aria-expanded": "false",
    "aria-controls": id,
    "aria-label": `What is ${term}?`,
  });
  button.appendChild(icon("info"));
  button.addEventListener("click", () => {
    const open = note.hidden;
    note.hidden = !open;
    button.setAttribute("aria-expanded", open ? "true" : "false");
  });
  return { button, note };
}
