/**
 * Plaid's web Link (PLAN §6, §7): the types, the stored session for the OAuth round trip and Link's error wording.
 * The script loader is `plaidScript.ts`, imported only when Link opens, so it isn't in any page's first load. The
 * browser only ever holds a short-lived `link_token` and Link's `public_token`; access tokens stay on the server.
 */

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
