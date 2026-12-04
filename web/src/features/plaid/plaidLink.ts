/**
 * Plaid's web Link (PLAN §6, §7): its script is loaded from Plaid's CDN on first use, never bundled, and the only
 * third-party script the CSP allows (by this exact URL). The browser only ever holds a short-lived `link_token` and
 * Link's `public_token`; access tokens stay on the server.
 */

/** The one third-party script (CSP `script-src` lists this exact URL; Plaid doesn't version-pin it). */
export const PLAID_LINK_SCRIPT = "https://cdn.plaid.com/link/v2/stable/link-initialize.js";

export interface PlaidLinkError {
  error_type?: string;
  error_code?: string;
  error_message?: string | null;
  display_message?: string | null;
}

export interface PlaidSuccessMetadata {
  institution: { name: string; institution_id: string } | null;
  accounts: { id: string; name: string; mask: string | null; type: string; subtype: string | null }[];
}

export interface PlaidCreateConfig {
  token: string;
  /** The OAuth return URL (with `oauth_state_id`): resumes the Link session the bank's page interrupted. */
  receivedRedirectUri?: string;
  onSuccess: (publicToken: string, metadata: PlaidSuccessMetadata) => void;
  onExit: (error: PlaidLinkError | null, metadata: unknown) => void;
  onLoad?: () => void;
}

export interface PlaidHandler {
  open: () => void;
  exit: (options?: { force?: boolean }) => void;
  destroy: () => void;
}

export interface PlaidGlobal {
  create: (config: PlaidCreateConfig) => PlaidHandler;
}

declare global {
  interface Window {
    Plaid?: PlaidGlobal;
  }
}

let loading: Promise<PlaidGlobal> | null = null;

/** How long the script may take before "Opening Plaid…" gives up (a hung CDN request). */
export const PLAID_SCRIPT_TIMEOUT_MS = 15_000;

/**
 * Adds Plaid's script once, the first time Link opens (no page loads it otherwise). Rejects when it fails to load or
 * takes longer than [timeoutMs]; either way the tag is removed so the next attempt adds it again.
 */
export function loadPlaidLink(timeoutMs = PLAID_SCRIPT_TIMEOUT_MS): Promise<PlaidGlobal> {
  if (window.Plaid) return Promise.resolve(window.Plaid);
  loading ??= new Promise<PlaidGlobal>((resolve, reject) => {
    const script = document.createElement("script");
    const fail = (why: string) => {
      clearTimeout(timer);
      script.onload = null;
      script.onerror = null;
      script.remove();
      loading = null;
      reject(new Error(why));
    };
    const timer = setTimeout(() => fail("Plaid Link took too long to load"), timeoutMs);
    script.src = PLAID_LINK_SCRIPT;
    script.async = true;
    script.onload = () => {
      if (!window.Plaid) return fail("Plaid Link didn't start");
      clearTimeout(timer);
      resolve(window.Plaid);
    };
    // Offline or blocked.
    script.onerror = () => fail("Plaid Link didn't load");
    document.head.appendChild(script);
  });
  return loading;
}

/** The Link session a bank's OAuth page interrupts: what /plaid/oauth/ needs to resume it. */
export interface StoredLink {
  linkToken: string;
  /** Set when the session is Fix (update mode) for this connection. */
  fixItemId: string | null;
}

const KEY = "qs.plaid.link";

/** Kept only for the OAuth round trip (sessionStorage: this tab, this visit). */
export function storeLink(link: StoredLink) {
  try {
    sessionStorage.setItem(KEY, JSON.stringify(link));
  } catch {
    // Storage unavailable: an OAuth bank can't resume, every other bank still links.
  }
}

/** Removes the stored link on any Link exit or success. */
export function clearLink() {
  try {
    sessionStorage.removeItem(KEY);
  } catch {
    // Nothing stored.
  }
}

/** The OAuth return: reads the stored link and removes it at once (it's used once). */
export function takeLink(): StoredLink | null {
  let raw: string | null = null;
  try {
    raw = sessionStorage.getItem(KEY);
  } catch {
    return null;
  }
  clearLink();
  if (!raw) return null;
  try {
    const v = JSON.parse(raw) as Partial<StoredLink>;
    return typeof v.linkToken === "string" ? { linkToken: v.linkToken, fixItemId: typeof v.fixItemId === "string" ? v.fixItemId : null } : null;
  } catch {
    return null;
  }
}

/** Plaid's own words when Link failed (`display_message`, else `error_message`); null when the person closed it. */
export const exitMessage = (error: PlaidLinkError | null): string | null => error?.display_message || error?.error_message || null;
