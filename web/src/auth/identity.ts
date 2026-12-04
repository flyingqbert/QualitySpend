/**
 * The identity provider behind `TokenSource` (PLAN §6): Firebase on the web, injected so it can be swapped for a fake in
 * tests (the Firebase web app isn't registered yet). Everything here is provider-neutral; `firebaseIdentity.ts` is the
 * real one.
 */

export type ProviderId = "google" | "apple";

export interface IdentityUser {
  uid: string;
  email: string | null;
  displayName: string | null;
}

export interface Identity {
  /**
   * Calls back with the signed-in user (or null) once the stored sign-in is known, then on every change (sign-in,
   * sign-out, another tab signing out). Returns the unsubscribe.
   */
  onUserChanged(callback: (user: IdentityUser | null) => void): () => void;
  /** The ID token for `Authorization: Bearer`, or null when signed out. */
  getIdToken(forceRefresh: boolean): Promise<string | null>;
  /** Google or Apple in a popup; where popups are blocked, a full-page redirect (this promise then never settles). */
  signInWithProvider(provider: ProviderId): Promise<void>;
  /** After a redirect sign-in: throws a [SignInError] when it failed, resolves otherwise (also when there was none). */
  completeRedirect(): Promise<void>;
  /** Emails a one-time sign-in link that comes back to [continueUrl]. */
  sendEmailLink(email: string, continueUrl: string): Promise<void>;
  /** Whether [url] is a sign-in link Firebase sent. */
  isEmailLink(url: string): Promise<boolean>;
  completeEmailLink(email: string, url: string): Promise<void>;
  signOut(): Promise<void>;
  /** Deletes the identity-provider user (after Delete account removed our data). Best effort. */
  deleteUser(): Promise<void>;
}

/** Why a sign-in didn't finish. A cancelled one (popup closed) is silent; the others show [message]. */
export class SignInError extends Error {
  constructor(
    message: string,
    readonly cancelled = false,
  ) {
    super(message);
    this.name = "SignInError";
  }
}

export type SignInStep = ProviderId | "emailSend" | "emailLink";

const PROVIDER_NAME: Record<ProviderId, string> = { google: "Google", apple: "Apple" };

/** Popups the browser blocked or can't open: fall back to a full-page redirect. */
export const POPUP_FALLBACK_CODES: readonly string[] = ["auth/popup-blocked", "auth/operation-not-supported-in-this-environment"];

const CANCEL_CODES: readonly string[] = ["auth/popup-closed-by-user", "auth/cancelled-popup-request", "auth/user-cancelled"];

const NOT_SET_UP_CODES: readonly string[] = [
  "auth/operation-not-allowed",
  "auth/unauthorized-domain",
  "auth/configuration-not-found",
  "auth/invalid-api-key",
  "auth/unauthorized-continue-uri",
  "auth/invalid-continue-uri",
];

function errorCode(e: unknown): string | null {
  const code = (e as { code?: unknown } | null)?.code;
  return typeof code === "string" ? code : null;
}

/** Firebase's error (by its `code`) in the words Android uses (FirebaseAuthGateway's SignInFailure). */
export function toSignInError(e: unknown, step: SignInStep): SignInError {
  if (e instanceof SignInError) return e;
  const code = errorCode(e);
  if (code && CANCEL_CODES.includes(code)) return new SignInError("Cancelled", true);
  if (code === "auth/network-request-failed") return new SignInError("You're offline. Try again.");
  const what = step === "google" || step === "apple" ? PROVIDER_NAME[step] : "Email";
  if (code && NOT_SET_UP_CODES.includes(code)) return new SignInError(`${what} sign-in isn't set up yet.`);
  if (code === "auth/account-exists-with-different-credential") {
    return new SignInError("That email already signs in another way. Use the one you used before.");
  }
  if (code === "auth/too-many-requests") return new SignInError("Too many tries. Wait a minute, then try again.");
  switch (step) {
    case "google":
    case "apple":
      return new SignInError(`Couldn't sign in with ${PROVIDER_NAME[step]}. Try again.`);
    case "emailSend":
      if (code === "auth/invalid-email") return new SignInError(INVALID_EMAIL);
      return new SignInError("Couldn't send the link. Try again.");
    case "emailLink":
      if (code === "auth/invalid-action-code" || code === "auth/expired-action-code") {
        return new SignInError("That link has expired or was already used. Send a new one.");
      }
      if (code === "auth/invalid-email") return new SignInError("That link was sent to a different email address.");
      return new SignInError("Couldn't sign in with that link. Send a new one.");
  }
}

export const INVALID_EMAIL = "Enter a valid email address.";

/** Android's SignInUiState.EMAIL. */
export function isEmailAddress(s: string): boolean {
  return /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(s.trim());
}

/** The address a sign-in link was sent to, so this browser can finish without asking again (not a credential). */
export const EMAIL_FOR_SIGN_IN_KEY = "qs.emailForSignIn";

/** Seconds before "Resend link" works again (Android's RESEND_COOLDOWN_S). */
export const RESEND_COOLDOWN_S = 30;
