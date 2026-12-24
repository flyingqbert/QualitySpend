"use client";

import { useQueryClient } from "@tanstack/react-query";
import dynamic from "next/dynamic";
import { usePathname } from "next/navigation";
import { createContext, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useApi } from "@/auth/SessionProvider";
import { useMe } from "@/data/account";
import { familyOwnerName } from "@/data/family";
import { markGuideSeen, usePendingGuides } from "@/data/guides";
import { GUIDES, WELCOME_SEEN, capabilitiesOf, shellSheetBlocks, welcomeDue, type ShellSheet } from "@/display";
import { usePlaidLink } from "@/features/plaid/PlaidLinkProvider";

/** Its own chunk: fetched only when Getting started opens (it draws Bills', Rules' and Accounts' pieces). */
const WelcomeGuide = dynamic(() => import("@/features/welcome/WelcomeGuide").then((m) => m.WelcomeGuide), { ssr: false });

interface WelcomeApi {
  /** A replay (Accounts › Getting started, Developer options): opens at page 1 and never changes what's seen. */
  replay: () => void;
  /** Getting started is open or about to open by itself: Bills' first-visit guide waits (`ShellSheetOrder`). */
  busy: boolean;
}

const WelcomeContext = createContext<WelcomeApi>({ replay: () => undefined, busy: false });

export const useWelcome = (): WelcomeApi => useContext(WelcomeContext);

type Open = { replay: boolean; person: string | null; canManageBanks: boolean; canJoinFamily: boolean; ownerName: string | null };

/**
 * Getting started's host in the signed-in shell (design/onboarding/plan.md §1.1, §1.3, §1.4): it opens by itself over
 * whatever page shows once `me` has loaded, when `welcomeDue` says so (web: neither `welcome` nor `welcome_web` seen or
 * pending here), and not while something above it in the shell order is under way (the Join a family page; Plaid Link,
 * which re-auth uses). Seen (`welcome_web`) is written once: when the last page opens or on the first way out,
 * whichever comes first (pending in localStorage, then `seenGuides`, then the PUT). Pages keep the role they opened with.
 */
export function WelcomeHost({ children }: { children: ReactNode }) {
  const api = useApi();
  const qc = useQueryClient();
  const me = useMe().data;
  const pending = usePendingGuides(me?.userId);
  const pathname = usePathname();
  const plaid = usePlaidLink();
  const above: ShellSheet[] = [];
  if (pathname.startsWith("/join")) above.push("JoinFamily");
  if (plaid.busy || plaid.preparing !== null) above.push("Reauth");
  const due = welcomeDue(me, "web", pending, shellSheetBlocks("Welcome", above));

  const person = me?.userId ?? null;
  const [open, setOpen] = useState<Open | null>(null);
  const written = useRef(false);
  /** Whom it last opened by itself for: one auto-open per person per page load (Strict Mode runs effects twice). */
  const autoOpenedFor = useRef<string | null>(null);
  const openFor = (m: typeof me, replay: boolean): Open => {
    const c = capabilitiesOf(m);
    return { replay, person: m?.userId ?? null, canManageBanks: c.canManageBanks, canJoinFamily: c.canJoinFamily, ownerName: familyOwnerName(m, undefined) };
  };

  // Opens by itself once it's due; seen is written soon after, so it doesn't open again.
  useEffect(() => {
    if (!due || !me || open !== null || autoOpenedFor.current === me.userId) return;
    autoOpenedFor.current = me.userId;
    written.current = false;
    setOpen(openFor(me, false));
  }, [due, me, open]); // eslint-disable-line react-hooks/exhaustive-deps

  // Someone else signed in while it was open: it closes, and nothing is written for them.
  useEffect(() => {
    if (open && open.person !== person) setOpen(null);
  }, [open, person]);

  const mine = open !== null && open.person === person;
  const write = () => {
    written.current = true;
    void markGuideSeen(api, qc, GUIDES.welcomeWeb);
  };
  const onPage = (page: number) => {
    if (open && mine && WELCOME_SEEN.writesOnPage(page, "web", written.current, open.replay)) write();
  };
  const onClose = () => {
    if (open && mine && WELCOME_SEEN.writesOnLeave(written.current, open.replay)) write();
    setOpen(null);
  };
  const replay = () => {
    written.current = false;
    setOpen(openFor(me, true));
  };

  const busy = due || open !== null;
  // `replay` reads this render's `me`.
  const value = useMemo<WelcomeApi>(() => ({ replay, busy }), [busy, me]); // eslint-disable-line react-hooks/exhaustive-deps
  return (
    <WelcomeContext.Provider value={value}>
      {children}
      {open && mine ? <WelcomeGuide canManageBanks={open.canManageBanks} canJoinFamily={open.canJoinFamily} ownerName={open.ownerName} onClose={onClose} onPage={onPage} /> : null}
    </WelcomeContext.Provider>
  );
}
