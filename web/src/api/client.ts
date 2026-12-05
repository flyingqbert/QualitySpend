import createClient from "openapi-fetch";
import { fromCode, fromResponse, fromThrown, isAbort, TERMINAL_CODES, type AppError } from "./errors";
import type { paths } from "./schema";

/**
 * Typed API client (PLAN §7): openapi-fetch over the generated `schema.d.ts`, with one fetch wrapper that adds the
 * headers, a 15s timeout, the 401 single-flight refresh, the terminal sign-out codes and the 426 banner.
 */

/**
 * The spec lists the device/version headers on every operation (X-Device-Id is required). The wrapper always adds
 * them, so calls don't pass them: strip `header` from each operation's parameters.
 */
type WithoutHeaders<Op> = Op extends { parameters: infer P }
  ? Omit<Op, "parameters"> & { parameters: Omit<P, "header"> & { header?: never } }
  : Op;
export type ApiPaths = {
  [Path in keyof paths]: { [Method in keyof paths[Path]]: Method extends "parameters" ? paths[Path][Method] : WithoutHeaders<paths[Path][Method]> };
};

/** Where the bearer token comes from: Firebase later, the dev user today. */
export interface TokenSource {
  /** The bearer token, or null when signed out. `forceRefresh` asks the identity provider for a new one. */
  getToken(forceRefresh: boolean): Promise<string | null>;
}

export interface DeviceInfo {
  id: string;
  name: string;
  timeZone: string;
}

export interface ApiClientOptions {
  baseUrl: string;
  tokens: TokenSource;
  device: DeviceInfo;
  /** X-Client-Version. */
  version: string;
  /** device_signed_out, account_deleted, not_invited, or unauthorized after the one retry: called once, then the client is spent. */
  onSessionEnded: (reason: AppError) => void;
  /** 426 upgrade_required. */
  onUpgradeRequired: () => void;
  fetch?: (request: Request) => Promise<Response>;
  timeoutMs?: number;
}

/** The headers the web sends, and nothing else (the backend's CORS allows exactly these: PLAN §7, CorsTest). */
export function clientHeaders(device: DeviceInfo, version: string, token: string | null): Record<string, string> {
  return {
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    "X-Device-Id": device.id,
    "X-Device-Name": device.name,
    "X-Device-Platform": "web",
    "X-Client-Platform": "web",
    "X-Client-Version": version,
    "X-Time-Zone": device.timeZone,
  };
}

async function errorCode(res: Response): Promise<string | null> {
  try {
    const body = (await res.clone().json()) as { code?: unknown };
    return typeof body.code === "string" ? body.code : null;
  } catch {
    return null;
  }
}

/**
 * The fetch every call goes through. On `401 unauthorized` it refreshes the token once for all concurrent callers
 * (single flight: a request sent before a refresh finished just retries with the new token) and retries each request
 * once. Terminal codes are never retried; they end the session (once).
 */
export function createAuthedFetch(o: ApiClientOptions): (request: Request) => Promise<Response> {
  const doFetch = o.fetch ?? ((r: Request) => globalThis.fetch(r));
  const timeoutMs = o.timeoutMs ?? 15_000;
  let generation = 0;
  let refreshing: Promise<boolean> | null = null;
  let ended = false;

  const end = (reason: AppError) => {
    if (ended) return;
    ended = true;
    o.onSessionEnded(reason);
  };

  /** Resolves true when there's a token newer than the one the request used. */
  const refresh = (sentAt: number): Promise<boolean> => {
    if (sentAt < generation) return Promise.resolve(true);
    refreshing ??= o.tokens
      .getToken(true)
      .then((token) => {
        generation++;
        return token !== null;
      })
      .catch(() => false)
      .finally(() => {
        refreshing = null;
      });
    return refreshing;
  };

  const send = async (template: Request, token: string | null) => {
    const headers = new Headers(template.headers);
    for (const [k, v] of Object.entries(clientHeaders(o.device, o.version, token))) headers.set(k, v);
    const signal = AbortSignal.any([template.signal, AbortSignal.timeout(timeoutMs)]);
    return doFetch(new Request(template.clone(), { headers, signal }));
  };

  return async (request: Request) => {
    const template = request.clone();
    const sentAt = generation;
    let res = await send(template, await o.tokens.getToken(false));
    if (res.status === 426) o.onUpgradeRequired();
    if (res.status === 403 && (await errorCode(res)) === "not_invited") {
      end(fromCode(403, "not_invited", null));
      return res;
    }
    if (res.status !== 401) return res;

    const code = await errorCode(res);
    if ((TERMINAL_CODES as readonly (string | null)[]).includes(code)) {
      end(fromCode(401, code, null));
      return res;
    }
    if (ended || !(await refresh(sentAt))) {
      end(fromCode(401, "unauthorized", null));
      return res;
    }
    res = await send(template, await o.tokens.getToken(false));
    if (res.status === 401) end(fromCode(401, (await errorCode(res)) ?? "unauthorized", null));
    if (res.status === 426) o.onUpgradeRequired();
    return res;
  };
}

export function createApiClient(o: ApiClientOptions) {
  return createClient<ApiPaths>({ baseUrl: o.baseUrl.replace(/\/+$/, ""), fetch: createAuthedFetch(o) });
}

export type Api = ReturnType<typeof createApiClient>;

export type ApiResult<T> = { ok: true; value: T } | { ok: false; error: AppError };

/** Turns an openapi-fetch call into an ApiResult: nothing throws to the UI except a caller's own abort. */
export async function call<R extends { response: Response; data?: unknown; error?: unknown }>(
  pending: Promise<R>,
): Promise<ApiResult<Exclude<R["data"], undefined>>> {
  try {
    const r = await pending;
    if (r.response.ok) return { ok: true, value: r.data as Exclude<R["data"], undefined> };
    return { ok: false, error: fromResponse(r.response.status, r.error) };
  } catch (e) {
    if (isAbort(e)) throw e;
    return { ok: false, error: fromThrown(e) };
  }
}

/** For query functions: the value, or throw the AppError (TanStack Query keeps it as the query's error). */
export async function unwrap<R extends { response: Response; data?: unknown; error?: unknown }>(pending: Promise<R>) {
  const result = await call(pending);
  if (!result.ok) throw result.error;
  return result.value;
}
