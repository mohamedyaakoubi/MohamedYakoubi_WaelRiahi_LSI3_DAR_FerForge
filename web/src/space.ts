// The space (tenant) the page shows. Each organizer runs their own space on the server; a link
// names it with ?space=<id>, and a reviewer's code finds its space at enrollment. Without either,
// the page shows the server owner's space, "main".

export const MAIN = "main";
const ID = /^[a-z0-9](?:[a-z0-9-]{0,18}[a-z0-9])?$/u;

export function validSpace(id: string): boolean {
  return ID.test(id);
}

/** The space named by the page's address, or null when the address names none (or a malformed one). */
export function spaceFromAddress(search: string): string | null {
  const named = new URLSearchParams(search).get("space");
  return named !== null && validSpace(named) ? named : null;
}

let active = MAIN;

export function spaceId(): string {
  return active;
}

export function setSpace(id: string): void {
  active = validSpace(id) ? id : MAIN;
}

/** Adds the space to a gateway path; the main space adds nothing, so its links stay as they were. */
export function withSpace(path: string, id: string = active): string {
  if (id === MAIN) return path;
  return `${path}${path.includes("?") ? "&" : "?"}space=${encodeURIComponent(id)}`;
}

/** The page's own address for a space, keeping the tab (#ranking, #review...). */
export function addressFor(id: string, location: { pathname: string; search: string; hash: string }): string {
  const params = new URLSearchParams(location.search);
  if (id === MAIN) params.delete("space");
  else params.set("space", id);
  const query = params.toString();
  return `${location.pathname}${query === "" ? "" : `?${query}`}${location.hash}`;
}
