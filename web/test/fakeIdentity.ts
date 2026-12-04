import { vi } from "vitest";
import { SignInError, type Identity, type IdentityUser } from "@/auth/identity";

/**
 * A scripted identity provider for component tests (the Firebase web app isn't registered yet): sign-ins succeed by
 * default and flip the user; [fail] makes the next call of a method reject.
 */
export function fakeIdentity(initial: IdentityUser | null = null) {
  let user = initial;
  const listeners = new Set<(u: IdentityUser | null) => void>();
  const failures = new Map<string, unknown>();
  const take = (method: string) => {
    const f = failures.get(method);
    failures.delete(method);
    if (f !== undefined) throw f;
  };
  const set = (u: IdentityUser | null) => {
    user = u;
    for (const l of listeners) l(u);
  };
  const matt: IdentityUser = { uid: "firebase-matt", email: "matt@example.com", displayName: "Matt" };
  const identity = {
    onUserChanged: vi.fn((cb: (u: IdentityUser | null) => void) => {
      listeners.add(cb);
      queueMicrotask(() => cb(user));
      return () => void listeners.delete(cb);
    }),
    getIdToken: vi.fn(async (force: boolean) => (user ? `id-token${force ? "-fresh" : ""}` : null)),
    signInWithProvider: vi.fn<Identity["signInWithProvider"]>(async () => {
      take("signInWithProvider");
      set(matt);
    }),
    completeRedirect: vi.fn(async () => take("completeRedirect")),
    sendEmailLink: vi.fn<Identity["sendEmailLink"]>(async () => take("sendEmailLink")),
    isEmailLink: vi.fn(async (url: string) => url.includes("oobCode=")),
    completeEmailLink: vi.fn<Identity["completeEmailLink"]>(async () => {
      take("completeEmailLink");
      set(matt);
    }),
    signOut: vi.fn(async () => set(null)),
    deleteUser: vi.fn(async () => undefined),
  } satisfies Identity;
  return {
    identity,
    /** The next call of [method] rejects with [error] (a SignInError message by default). */
    fail(method: keyof Identity, error: unknown = new SignInError("Couldn't sign in with Google. Try again.")) {
      failures.set(method, error);
    },
    /** Another tab signed in or out. */
    set,
  };
}
