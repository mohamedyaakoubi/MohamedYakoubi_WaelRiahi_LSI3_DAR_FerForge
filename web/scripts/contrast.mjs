// Measures the text and control-edge contrast of the colour pairs in src/styles.css,
// in both themes (WCAG 2 relative luminance). Exits 1 when a pair is under its limit.
// Run: npm run contrast
import { readFileSync } from "node:fs";

const css = readFileSync(new URL("../src/styles.css", import.meta.url), "utf8");

function theme(name) {
  const m = new RegExp(`html\\[data-bs-theme="${name}"\\]\\s*\\{([^}]*)\\}`, "u").exec(css);
  if (!m) throw new Error(`no ${name} block`);
  const vars = new Map();
  for (const v of m[1].matchAll(/--ff-([a-z0-9-]+):\s*(#[0-9a-fA-F]{6})/gu)) vars.set(v[1], v[2]);
  return vars;
}

function lum(hex) {
  const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255);
  const lin = c.map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
  return 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2];
}

function ratio(a, b) {
  const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

// [foreground, background, minimum, what it is]
const PAIRS = [
  ["text", "bg", 4.5, "body text on the page"],
  ["text", "surface", 4.5, "text on a panel or note"],
  ["text", "input", 4.5, "text in a field"],
  ["text-2", "bg", 4.5, "secondary text on the page"],
  ["text-2", "surface", 4.5, "secondary text on a panel"],
  ["text-2", "input", 4.5, "secondary text in a field"],
  ["accent", "bg", 4.5, "accent text (Live, hover) on the page"],
  ["accent", "surface", 4.5, "accent text on a panel"],
  ["btn-text", "btn-bg", 4.5, "primary button text"],
  ["text", "btn-quiet-bg", 4.5, "plain button text"],
  ["text", "pressed-bg", 4.5, "selected theme button and hover"],
  ["text-2", "bg", 4.5, "disabled button text on the page"],
  ["warn-text", "bg", 4.5, "amber text (reconnecting, required) on the page"],
  ["text", "warn-bg", 4.5, "text in a warning note"],
  ["warn-text", "warn-bg", 4.5, "icon colour in a warning note"],
  ["text", "info-bg", 4.5, "text in an info note"],
  ["error", "bg", 4.5, "error text on the page"],
  ["error", "surface", 4.5, "error text on a panel"],
  ["border-strong", "bg", 3, "edge of a control on the page"],
  ["border-strong", "input", 3, "edge of a field"],
  ["check", "input", 3, "checked box against the field"],
  ["focus", "bg", 3, "focus ring on the page"],
  ["accent", "bg", 3, "selected tab underline"],
];

let failed = 0;
for (const name of ["dark", "light"]) {
  const t = theme(name);
  console.log(`\n${name} theme`);
  for (const [fg, bg, min, what] of PAIRS) {
    const a = t.get(fg);
    const b = t.get(bg);
    if (!a || !b) throw new Error(`missing ${fg} or ${bg} in ${name}`);
    const r = ratio(a, b);
    const ok = r >= min;
    if (!ok) failed++;
    console.log(
      `${ok ? "ok  " : "FAIL"} ${r.toFixed(2).padStart(5)} (min ${min})  ${fg} ${a} on ${bg} ${b}: ${what}`,
    );
  }
  // White tick inside a checked box.
  const tick = ratio("#ffffff", t.get("check"));
  if (tick < 3) failed++;
  console.log(`${tick >= 3 ? "ok  " : "FAIL"} ${tick.toFixed(2).padStart(5)} (min 3)  white tick on checked box`);
}
if (failed > 0) {
  console.log(`\n${failed} pair(s) under the limit`);
  process.exit(1);
}
console.log("\nAll pairs pass.");
