/**
 * Build-time settings. `NEXT_PUBLIC_*` values are inlined by Next at build time, so a production build without
 * NEXT_PUBLIC_DEV_AUTH=1 drops the dev-user code (`pnpm check` greps the export to prove it).
 */

/** The API's origin. Local development: the backend from `./gradlew :backend:run`. */
export const DEFAULT_API_BASE = process.env.NEXT_PUBLIC_API_BASE_URL || "http://localhost:8080";

/** Package version + git sha ("0.1.0+a9060c5"), set in next.config.ts; also written to /version.json. */
export const APP_VERSION = process.env.NEXT_PUBLIC_APP_VERSION || "0.0.0";

/** localhost, 127.0.0.1 or *.localhost: the only API bases the dev user may talk to (PLAN §6). */
export function isLocalApiBase(url: string): boolean {
  try {
    const host = new URL(url).hostname;
    return host === "localhost" || host === "127.0.0.1" || host.endsWith(".localhost");
  } catch {
    return false;
  }
}
