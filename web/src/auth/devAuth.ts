import { isLocalApiBase } from "@/config";
import type { TokenSource } from "@/api/client";

/**
 * The dev user (PLAN §6): `Authorization: Bearer dev-<name>`, accepted only by a backend with APP_ENV=local and
 * DEV_AUTH_ENABLED=true. Kept in sessionStorage (this tab only). Every caller checks
 * `process.env.NEXT_PUBLIC_DEV_AUTH === "1"` inline, so production builds drop this module.
 */

const USER_KEY = "qs.devUser";
const API_KEY = "qs.devApiBase";

export interface DevSession {
  user: string;
  apiBase: string;
}

/** Like Android's AuthManager: lowercase letters, digits, `_` and `-`; "matt" when empty. */
export function cleanDevUser(name: string): string {
  const clean = name.trim().toLowerCase().replace(/[^a-z0-9_-]/g, "-");
  return clean === "" ? "matt" : clean;
}

export function readDevSession(storage: Storage = sessionStorage): DevSession | null {
  const user = storage.getItem(USER_KEY);
  const apiBase = storage.getItem(API_KEY);
  if (!user || !apiBase || !isLocalApiBase(apiBase)) return null;
  return { user, apiBase };
}

/** Starts a dev session; null when the server isn't a local address (the dev user never talks to a real API). */
export function writeDevSession(name: string, apiBase: string, storage: Storage = sessionStorage): DevSession | null {
  const base = apiBase.trim().replace(/\/+$/, "");
  if (!isLocalApiBase(base)) return null;
  const session = { user: cleanDevUser(name), apiBase: base };
  storage.setItem(USER_KEY, session.user);
  storage.setItem(API_KEY, session.apiBase);
  return session;
}

export function devTokens(user: string): TokenSource {
  return { getToken: async () => `dev-${user}` };
}
