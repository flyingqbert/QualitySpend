"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { createApiClient, type Api, type TokenSource } from "@/api/client";
import { deviceId, deviceName, timeZone } from "@/api/device";
import type { AppError } from "@/api/errors";
import { APP_VERSION } from "@/config";
import { devTokens, readDevSession, writeDevSession } from "./devAuth";

export interface Session {
  api: Api;
  apiBase: string;
  /** This browser's X-Device-Name ("Chrome on Mac"). */
  deviceName: string;
  /** The dev user's name; null with a real sign-in. */
  devUser: string | null;
}

export type SessionStatus = "loading" | "signedIn" | "signedOut";

interface SessionContextValue {
  status: SessionStatus;
  session: Session | null;
  /** endSession ran (it navigates to Sign in itself, with the reason). */
  ended: boolean;
  /** 426 upgrade_required was seen: the app is blocked until it reloads. */
  upgradeRequired: boolean;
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

export function SessionProvider({ children }: { children: ReactNode }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<SessionStatus>("loading");
  const [session, setSession] = useState<Session | null>(null);
  const [upgradeRequired, setUpgradeRequired] = useState(false);
  const [ended, setEnded] = useState(false);
  const endRef = useRef<(reason: AppError | null) => void>(() => {});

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
      // Firebase sign-out goes here once the web app is registered (no Firebase wiring yet).
      setSession(null);
      setStatus("signedOut");
      setEnded(true);
      router.replace(reason ? `/sign-in/?reason=${encodeURIComponent(reason.kind)}` : "/sign-in/");
    },
    [queryClient, router],
  );
  endRef.current = endSession;

  useEffect(() => {
    if (process.env.NEXT_PUBLIC_DEV_AUTH === "1") {
      const dev = readDevSession();
      if (dev) {
        open(devTokens(dev.user), dev.apiBase, dev.user);
        return;
      }
    }
    setStatus("signedOut");
  }, [open]);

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
    () => ({ status, session, ended, upgradeRequired, signInDev, endSession }),
    [status, session, ended, upgradeRequired, signInDev, endSession],
  );
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}
