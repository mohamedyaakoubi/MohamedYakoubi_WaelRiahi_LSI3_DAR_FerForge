// Light, dark or auto. The choice is kept in localStorage. The first paint is handled by
// public/theme-init.js (a separate file, because the page's policy forbids inline scripts).

import { h, setChildren } from "./dom";

const KEY = "ff-theme";
export type Choice = "auto" | "light" | "dark";
const CHOICES: { value: Choice; label: string }[] = [
  { value: "auto", label: "Auto" },
  { value: "light", label: "Light" },
  { value: "dark", label: "Dark" },
];

export function readChoice(): Choice {
  try {
    const v = localStorage.getItem(KEY);
    return v === "light" || v === "dark" ? v : "auto";
  } catch {
    return "auto";
  }
}

function apply(choice: Choice): void {
  const dark =
    choice === "dark" ||
    (choice === "auto" && window.matchMedia("(prefers-color-scheme: dark)").matches);
  document.documentElement.setAttribute("data-bs-theme", dark ? "dark" : "light");
}

export function mountThemeSwitch(container: HTMLElement): void {
  let choice = readChoice();

  const render = () => {
    setChildren(
      container,
      ...CHOICES.map(({ value, label }) => {
        const b = h(
          "button",
          { type: "button", class: "theme-button", "aria-pressed": value === choice ? "true" : "false" },
          label,
        );
        b.addEventListener("click", () => {
          choice = value;
          try {
            if (value === "auto") localStorage.removeItem(KEY);
            else localStorage.setItem(KEY, value);
          } catch {
            // The choice still applies until the page is closed.
          }
          apply(choice);
          render();
        });
        return b;
      }),
    );
  };

  window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => {
    if (choice === "auto") apply("auto");
  });
  apply(choice);
  render();
}
