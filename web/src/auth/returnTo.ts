/**
 * Where to go after signing in, for a link opened while signed out (a family invite's `/join/?code=…`). Kept in
 * localStorage for an hour, so an email sign-in link that opens in a new tab still lands there. Only `/join` is
 * remembered: anything else goes to Overview as before.
 */
const KEY = "qs.returnTo";
const TTL_MS = 60 * 60 * 1000;

/** A same-site `/join` path (with its query); null for anything else. */
export function safeReturnPath(path: string | null | undefined): string | null {
  if (!path || !path.startsWith("/") || path.startsWith("//") || path.includes("\\")) return null;
  const pathname = path.split(/[?#]/, 1)[0]!;
  return pathname === "/join" || pathname === "/join/" ? path : null;
}

export function rememberReturnTo(path: string, now: number = Date.now()): void {
  const safe = safeReturnPath(path);
  if (!safe) return;
  try {
    localStorage.setItem(KEY, JSON.stringify({ path: safe, at: now }));
  } catch {
    // Storage can be unavailable (private mode): the person lands on Overview instead.
  }
}

/** The remembered path, if it's still fresh; doesn't clear it ([clearReturnTo] does, once used). */
export function readReturnTo(now: number = Date.now()): string | null {
  try {
    const raw = typeof localStorage === "undefined" ? null : localStorage.getItem(KEY);
    if (!raw) return null;
    const v = JSON.parse(raw) as { path?: unknown; at?: unknown };
    if (typeof v.path !== "string" || typeof v.at !== "number" || now - v.at > TTL_MS || now < v.at) return null;
    return safeReturnPath(v.path);
  } catch {
    return null;
  }
}

export function clearReturnTo(): void {
  try {
    localStorage.removeItem(KEY);
  } catch {
    // Nothing to clear.
  }
}
