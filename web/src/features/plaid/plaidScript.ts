import type { PlaidGlobal } from "./plaidLink";

/**
 * Plaid's Link script loader (PLAN §6, §7): the script comes from Plaid's CDN on first use, never bundled, and is the
 * only third-party script the CSP allows (by this exact URL). PlaidLinkProvider imports this module only when Link
 * opens (PLAN §10 P5: no Plaid code in Overview's first load).
 */

/** The one third-party script (CSP `script-src` lists this exact URL; Plaid doesn't version-pin it). */
export const PLAID_LINK_SCRIPT = "https://cdn.plaid.com/link/v2/stable/link-initialize.js";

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
