"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { createApiClient, type Api, type TokenSource } from "@/api/client";
import { deviceId, deviceName, timeZone } from "@/api/device";
import type { AppError } from "@/api/errors";
import { APP_VERSION, DEFAULT_API_BASE } from "@/config";
import { devTokens, readDevSession, writeDevSession } from "./devAuth";
import { createFirebaseIdentity, firebaseConfig } from "./firebaseIdentity";
import type { Identity } from "./identity";

export interface Session {
  api: Api;
  apiBase: string;
  /** This browser's X-Device-Name ("Chrome on Mac"). */
  deviceName: string;
  /** The dev user's name; null with a real sign-in. */
  devUser: string | null;
}

/**
 * The identity provider: Firebase when NEXT_PUBLIC_FIREBASE_* are set, else null (only the dev user can sign in). Dev
 * builds also take a stand-in from `window.__qsTestIdentity` (Playwright); production drops that branch.
 */
export function defaultIdentity(): Identity | null {
  if (process.env.NEXT_PUBLIC_DEV_AUTH === "1") {
    const stub = (window as Window & { __qsTestIdentity?: Identity }).__qsTestIdentity;
    if (stub) return stub;
  }
  const config = firebaseConfig();
  return config ? createFirebaseIdentity(config) : null;
}

export type SessionStatus = "loading" | "signedIn" | "signedOut";

interface SessionContextValue {
  status: SessionStatus;
  session: Session | null;
  /** endSession ran (it navigates to Sign in itself, with the reason). */
  ended: boolean;
  /** 426 upgrade_required was seen: the app is blocked until it reloads. */
  upgradeRequired: boolean;
  /** Google, Apple and email sign-in; null when this build has no Firebase config. */
  identity: Identity | null;
  /** Dev builds against a local API only; returns false when the server isn't local. */
  signInDev: (name: string, apiBase: string) => boolean;
  /**
   * Ends the session (PLAN §6): cancels and clears every query, clears sessionStorage, signs out of the identity
   * provider and goes to Sign in, with the reason when it wasn't the person's own choice.
   */
  endSession: (reason: AppError | null) => void;
}

const SessionContext = createContext<SessionContextValue | null>(null);

export function useSession(): SessionContextValue {
  const value = useContext(SessionContext);
  if (!value) throw new Error("useSession outside SessionProvider");
  return value;
}

/** The signed-in session's API client (only inside the signed-in shell). */
export function useApi(): Api {
  const { session } = useSession();
  if (!session) throw new Error("useApi without a session");
  return session.api;
}

/**
 * [identity]: tests pass a fake (or null); left out, it's [defaultIdentity], made on mount (it reads `window`).
 */
export function SessionProvider({ children, identity: given }: { children: ReactNode; identity?: Identity | null }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<SessionStatus>("loading");
  const [session, setSession] = useState<Session | null>(null);
  const [upgradeRequired, setUpgradeRequired] = useState(false);
  const [ended, setEnded] = useState(false);
  const [identity, setIdentity] = useState<Identity | null>(null);
  const endRef = useRef<(reason: AppError | null) => void>(() => {});
  /** The identity user the open session belongs to (null: none, or the dev user). */
  const openUid = useRef<string | null>(null);

  const open = useCallback((tokens: TokenSource, apiBase: string, devUser: string | null) => {
    const device = { id: deviceId(), name: deviceName(navigator.userAgent), timeZone: timeZone() };
    const api = createApiClient({
      baseUrl: apiBase,
      tokens,
      device,
      version: APP_VERSION,
      onSessionEnded: (reason) => endRef.current(reason),
      onUpgradeRequired: () => setUpgradeRequired(true),
    });
    setSession({ api, apiBase, deviceName: device.name, devUser });
    setStatus("signedIn");
    setEnded(false);
  }, []);

  const endSession = useCallback(
    (reason: AppError | null) => {
      void queryClient.cancelQueries();
      queryClient.clear();
      try {
        sessionStorage.clear();
      } catch {
        // Storage can be unavailable (private mode); nothing to clear then.
      }
      openUid.current = null;
      void identity?.signOut().catch(() => undefined);
      setSession(null);
      setStatus("signedOut");
      setEnded(true);
      router.replace(reason ? `/sign-in/?reason=${encodeURIComponent(reason.kind)}` : "/sign-in/");
    },
    [queryClient, router, identity],
  );
  endRef.current = endSession;

  useEffect(() => {
    const id = given !== undefined ? given : defaultIdentity();
    setIdentity(id);
    if (process.env.NEXT_PUBLIC_DEV_AUTH === "1") {
      const dev = readDevSession();
      if (dev) {
        open(devTokens(dev.user), dev.apiBase, dev.user);
        return;
      }
    }
    if (!id) {
      setStatus("signedOut");
      return;
    }
    const tokens: TokenSource = { getToken: (force) => id.getIdToken(force) };
    return id.onUserChanged((user) => {
      if (user) {
        if (openUid.current === user.uid) return;
        queryClient.clear();
        openUid.current = user.uid;
        open(tokens, DEFAULT_API_BASE, null);
      } else if (openUid.current !== null) {
        // Signed out elsewhere (another tab): end here too.
        endRef.current(null);
      } else {
        setStatus((s) => (s === "loading" ? "signedOut" : s));
      }
    });
  }, [open, given, queryClient]);

  const signInDev = useCallback(
    (name: string, apiBase: string) => {
      // Inline check (not a shared constant) so the bundler drops the branch, and the dev code, from production.
      if (process.env.NEXT_PUBLIC_DEV_AUTH === "1") {
        const dev = writeDevSession(name, apiBase);
        if (!dev) return false;
        queryClient.clear();
        open(devTokens(dev.user), dev.apiBase, dev.user);
        return true;
      }
      return false;
    },
    [open, queryClient],
  );

  const value = useMemo(
    () => ({ status, session, ended, upgradeRequired, identity, signInDev, endSession }),
    [status, session, ended, upgradeRequired, identity, signInDev, endSession],
  );
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}
