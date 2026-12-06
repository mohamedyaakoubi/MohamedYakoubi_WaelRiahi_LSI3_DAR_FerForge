const two = (n: number) => String(n).padStart(2, "0");

/** HH:MM:SS in the viewer's local time (a label only, never used to decide anything). */
export function clockText(d: Date): string {
  return `${two(d.getHours())}:${two(d.getMinutes())}:${two(d.getSeconds())}`;
}

/** 125000 -> "2:05"; 3725000 -> "1:02:05". */
export function durationText(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  if (h >= 24) return `${Math.floor(h / 24)} d ${two(h % 24)}:${two(m)}`; // a round of days: "6 d 23:59"
  return h > 0 ? `${h}:${two(m)}:${two(s)}` : `${m}:${two(s)}`;
}

/** 12000 -> "12 s"; 125000 -> "2 min 5 s". */
export function ageText(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  if (total < 60) return `${total} s`;
  return `${Math.floor(total / 60)} min ${total % 60} s`;
}
