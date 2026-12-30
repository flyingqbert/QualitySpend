/**
 * Port of `:shared` AppError (shared/.../core/Results.kt): every failed call becomes one of these, with
 * `readMessage` for failed loads/refreshes/syncs and `message` for failed saves. The words are tested against
 * `test/golden/errors.json`, exported from `:shared`, so Android, iOS and web say the same thing.
 */
export type AppErrorKind =
  | "offline"
  | "unauthorized"
  | "device_signed_out"
  | "account_deleted"
  | "not_invited"
  | "needs_reauth"
  | "duplicate_name"
  | "duplicate_rule"
  | "split_mismatch"
  | "already_linked"
  | "not_found"
  | "validation"
  | "count_changed"
  | "upgrade_required"
  | "plaid"
  | "owner_only"
  | "invalid_code"
  | "has_banks"
  | "already_member"
  | "server";

export interface AppError {
  kind: AppErrorKind;
  /** A save failed (shown after the optimistic change rolls back). */
  message: string;
  /** A load, refresh or sync failed. */
  readMessage: string;
  /** validation: the request field the server named ("goalCents"), when it did. */
  field?: string | null;
  /** server: the server's code, or `http_<status>`. */
  code?: string;
  /** needs_reauth: the connection to fix. */
  itemId?: string | null;
}

/** The server's error body (`ErrorResponse` in api/openapi.yaml). */
export interface ErrorBody {
  code?: string | null;
  message?: string | null;
  field?: string | null;
}

/** The codes that end the session at once, never retried (PLAN §6). */
export const TERMINAL_CODES = ["device_signed_out", "account_deleted", "not_invited"] as const;

const same = (kind: AppErrorKind, message: string, extra: Partial<AppError> = {}): AppError => ({ kind, message, readMessage: message, ...extra });

export const OFFLINE: AppError = { kind: "offline", message: "You're offline. Changes weren't saved.", readMessage: "You're offline. Try again." };

const UPGRADE = "This version of QualitySpend is out of date. Update the app to keep going.";

/** `AppError.fromCode`: maps the backend's ErrorResponse code (and HTTP status) to a typed error. */
export function fromCode(status: number, code: string | null | undefined, message: string | null | undefined, field?: string | null, itemId?: string | null): AppError {
  switch (code) {
    case "unauthorized":
      return same("unauthorized", "Sign in again to continue.");
    case "device_signed_out":
      return same("device_signed_out", "This device was signed out. Sign in again.");
    case "account_deleted":
      return same("account_deleted", "Your account was deleted. Sign in to start a new one.");
    case "not_invited":
      return same("not_invited", "This account isn't invited yet. QualitySpend is invite-only for now.");
    case "needs_reauth":
      return same("needs_reauth", "The bank needs you to sign in again.", { itemId: itemId ?? null });
    case "duplicate_name":
      return same("duplicate_name", message ?? "That name is already used.");
    case "duplicate_rule":
      return same("duplicate_rule", message ?? "You already have a rule for that. Edit it instead.");
    case "split_mismatch":
      return same("split_mismatch", message ?? "Split lines must add up to the total.");
    case "already_linked":
      return same("already_linked", message ?? "This bank login is already linked.");
    case "not_found":
      return same("not_found", message ?? "It's no longer there.");
    case "plaid_error":
      return same("plaid", "The bank connection had a problem. Try again.");
    case "upgrade_required":
      return same("upgrade_required", UPGRADE);
    case "bad_request":
    case "missing_device":
      return same("validation", message ?? "Check what you entered.", { field: field ?? null });
    case "goal_closed":
      return same("validation", message ?? "This goal is complete. Reopen it to change its history.", { field: null });
    case "already_paid":
      return same("validation", message ?? "That purchase is already paid from a goal.", { field: null });
    case "count_changed":
      return same("count_changed", message ?? "The list changed. Check it and try again.");
    // Family accounts (shared `AppError.OwnerOnly` … `AlreadyMember`; has_members, not_member, rate_limited are Validation).
    case "owner_only":
      return same("owner_only", message ?? "Only the family's owner can do this.");
    case "invalid_code":
      return same("invalid_code", message ?? "This code isn't valid for your email, or it has expired.");
    case "has_banks":
      return same("has_banks", message ?? "Remove your linked banks before joining a family.");
    case "already_member":
      return same("already_member", message ?? "Already in a family.");
    case "has_members":
      return same("validation", message ?? "People have joined your family. Remove them first.", { field: null });
    case "not_member":
      return same("validation", message ?? "You aren't in someone else's family.", { field: null });
    case "rate_limited":
      return same("validation", message ?? "Too many tries. Wait a moment and try again.", { field: null });
    // Retirement balances from Plaid: the server's sentence is fine to show (shared RetirementLinks.kt has them).
    case "balance_linked":
      return same("validation", message ?? "This balance syncs from linked accounts.", { field: null });
    case "account_taken":
      return same("validation", message ?? "This account was just linked to someone else.", { field: null });
    case "not_retirement":
      return same("validation", message ?? "This account can't count toward retirement.", { field: null });
    // Bills setup: the server's sentence names the card, label or month.
    case "name_until":
      return same("validation", message ?? "That name is still on your bills.", { field: field ?? "name" });
    case "label_in_use":
      return same("validation", message ?? "Another card already uses that label. Pick another label.", { field: null });
    case "card_removed":
      return same("validation", message ?? "This card was removed, so it can't be changed.", { field: null });
    case "undo_name_taken":
    case "undo_label_taken":
    case "undo_changed":
      return same("validation", message ?? "Can't undo. The card has changed since.", { field: null });
  }
  switch (status) {
    case 401:
      return same("unauthorized", "Sign in again to continue.");
    case 404:
      return same("not_found", "It's no longer there.");
    case 426:
      return same("upgrade_required", UPGRADE);
  }
  return { kind: "server", code: code ?? `http_${status}`, message: "Something went wrong. Try again.", readMessage: "Couldn't load. Try again." };
}

/** A non-2xx response with its parsed body (openapi-fetch's `error`). */
export function fromResponse(status: number, body: unknown): AppError {
  const b = (body && typeof body === "object" ? body : {}) as ErrorBody;
  return fromCode(status, b.code, b.message, b.field);
}

/** A thrown fetch: a TypeError (no connection) or our 15s timeout means offline. Anything else is a bug: rethrown. */
export function fromThrown(e: unknown): AppError {
  if (e instanceof TypeError) return OFFLINE;
  if (e instanceof DOMException && e.name === "TimeoutError") return OFFLINE;
  throw e;
}

/** An abort the caller asked for (a cancelled query), not a failure to show. */
export function isAbort(e: unknown): boolean {
  return e instanceof DOMException && e.name === "AbortError";
}
