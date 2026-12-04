"use client";

import { useQueryClient } from "@tanstack/react-query";
import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from "react";
import { fromCode, OFFLINE } from "@/api/errors";
import { useSession } from "@/auth/SessionProvider";
import { createLinkToken, exchangePublicToken, invalidateAfterSync, reauthComplete } from "@/data/connections";
import { ACCOUNTS_FIXED, accountsLinked } from "@/display";
import { useToast } from "@/ui";
import { clearLink, exitMessage, storeLink, takeLink, type PlaidGlobal, type PlaidHandler, type PlaidSuccessMetadata, type StoredLink } from "./plaidLink";

/** Which Link flow is being prepared: a new bank, or Fix (update mode) for one connection. */
export type LinkTarget = { kind: "new" } | { kind: "fix"; itemId: string };

/** How Link ended, for a caller that waits on it (the OAuth return page). */
export type LinkOutcome = "linked" | "exited" | "failed" | "nothing";

interface PlaidLinkApi {
  /** Creating a link token / loading Link for this target: its button shows "Opening Plaid…". */
  preparing: LinkTarget | null;
  /** Link is open or its result is being saved: no second flow starts. */
  busy: boolean;
  link: () => void;
  fix: (itemId: string) => void;
  /**
   * The OAuth return: resumes the stored Link session with the return URL, removing the stored token first. Resolves
   * when Link has finished (or at once with "nothing" when no session was stored).
   */
  resume: (receivedRedirectUri: string) => Promise<LinkOutcome>;
}

/** Link itself failed to start or finish (not a server answer): the generic save wording from the AppError port. */
const LINK_FAILED = fromCode(500, "internal", null);

/** Plaid's script loader, fetched only when Link opens (its own chunk; a failed chunk load reads as offline). */
const loadPlaidLink = () => import("./plaidScript").then((m) => m.loadPlaidLink());

const PlaidLinkContext = createContext<PlaidLinkApi | null>(null);

export function usePlaidLink(): PlaidLinkApi {
  const v = useContext(PlaidLinkContext);
  if (!v) throw new Error("usePlaidLink needs a <PlaidLinkProvider> above it");
  return v;
}

const sameTarget = (a: LinkTarget | null, b: LinkTarget) => a !== null && a.kind === b.kind && (a.kind === "new" || (b.kind === "fix" && a.itemId === b.itemId));
export const isPreparing = (p: LinkTarget | null, target: LinkTarget) => sameTarget(p, target);

/**
 * The Plaid Link flow (Android's PlaidLinkController): link token (`platform: "web"`) → Link → exchange, or Fix →
 * update mode → `reauth-complete`. It lives above the pages, so a flow finishes even if the page that started it is
 * left, and Accounts, Overview and the OAuth return share it. Results and failures are toasts (`.message` for a failed
 * save, Plaid's own words when Link fails, nothing when the person closes it).
 */
export function PlaidLinkProvider({ children }: { children: ReactNode }) {
  const { session } = useSession();
  const api = session?.api ?? null;
  const qc = useQueryClient();
  const toast = useToast();
  const [preparing, setPreparing] = useState<LinkTarget | null>(null);
  const [busy, setBusy] = useState(false);
  // Synchronous guard: a double click can't start two flows before state updates.
  const active = useRef(false);

  const end = useCallback(() => {
    active.current = false;
    setBusy(false);
    setPreparing(null);
  }, []);

  const finish = useCallback(
    async (link: StoredLink, publicToken: string, metadata: PlaidSuccessMetadata): Promise<LinkOutcome> => {
      if (!api) {
        end();
        return "failed";
      }
      const r = await (link.fixItemId
        ? reauthComplete(api, link.fixItemId)
        : exchangePublicToken(api, {
            publicToken,
            institutionId: metadata.institution?.institution_id ?? null,
            institutionName: metadata.institution?.name ?? null,
            accounts: (metadata.accounts ?? []).map((a) => ({ mask: a.mask, type: a.type, subtype: a.subtype })),
          })
      ).catch(() => ({ ok: false as const, error: LINK_FAILED }));
      toast.show({ message: r.ok ? (link.fixItemId ? ACCOUNTS_FIXED : accountsLinked(metadata.institution?.name ?? null)) : r.error.message });
      end();
      // A refetch either way: a failed exchange or re-auth may still have changed the server's state.
      void invalidateAfterSync(qc);
      return r.ok ? "linked" : "failed";
    },
    [api, qc, toast, end],
  );

  const open = useCallback(
    (plaid: PlaidGlobal, link: StoredLink, receivedRedirectUri?: string) =>
      new Promise<LinkOutcome>((resolve) => {
        let done = false;
        let handler: PlaidHandler | null = null;
        const settle = () => {
          done = true;
          clearLink();
          setPreparing(null);
          try {
            handler?.destroy();
          } catch {
            // Already gone.
          }
        };
        try {
          handler = plaid.create({
          token: link.linkToken,
          ...(receivedRedirectUri ? { receivedRedirectUri } : {}),
          onLoad: () => setPreparing(null),
          onSuccess: (publicToken, metadata) => {
            if (done) return;
            settle();
            void finish(link, publicToken, metadata).then(resolve);
          },
          onExit: (error) => {
            if (done) return;
            settle();
            const message = exitMessage(error);
            if (message) toast.show({ message });
            end();
            resolve("exited");
          },
          });
          handler.open();
        } catch {
          // Link couldn't start (Plaid's script threw): nothing is left open, stored or blocking the next attempt.
          if (done) return;
          settle();
          toast.show({ message: LINK_FAILED.message });
          end();
          resolve("failed");
        }
      }),
    [toast, end, finish],
  );

  const start = useCallback(
    async (target: LinkTarget) => {
      if (!api || active.current) return;
      active.current = true;
      setBusy(true);
      setPreparing(target);
      const fixItemId = target.kind === "fix" ? target.itemId : null;
      const token = await createLinkToken(api, fixItemId);
      if (!token.ok) {
        toast.show({ message: token.error.message });
        end();
        return;
      }
      let plaid: PlaidGlobal;
      try {
        plaid = await loadPlaidLink();
      } catch {
        toast.show({ message: OFFLINE.readMessage });
        end();
        return;
      }
      const link = { linkToken: token.value.linkToken, fixItemId };
      // Only for an OAuth bank's round trip to /plaid/oauth/; removed when Link ends either way.
      storeLink(link);
      await open(plaid, link);
    },
    [api, toast, end, open],
  );

  const resume = useCallback(
    async (receivedRedirectUri: string): Promise<LinkOutcome> => {
      // Removed on use, before anything else can fail.
      const link = takeLink();
      if (!link || !api || active.current) return "nothing";
      active.current = true;
      setBusy(true);
      let plaid: PlaidGlobal;
      try {
        plaid = await loadPlaidLink();
      } catch {
        toast.show({ message: OFFLINE.readMessage });
        end();
        return "failed";
      }
      return open(plaid, link, receivedRedirectUri);
    },
    [api, toast, end, open],
  );

  const value = useMemo<PlaidLinkApi>(
    () => ({
      preparing,
      busy,
      link: () => void start({ kind: "new" }),
      fix: (itemId) => void start({ kind: "fix", itemId }),
      resume,
    }),
    [preparing, busy, start, resume],
  );
  return <PlaidLinkContext.Provider value={value}>{children}</PlaidLinkContext.Provider>;
}
