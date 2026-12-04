import { beforeEach, describe, expect, it, vi } from "vitest";
import { createFirebaseIdentity, firebaseConfig, type FirebaseSdk } from "./firebaseIdentity";
import { isEmailAddress, SignInError, toSignInError } from "./identity";

/**
 * Firebase web sign-in against a scripted SDK (the web app isn't registered in Firebase yet, so nothing here talks to
 * Google): local persistence, popup → redirect fallback, silent cancel, email link, tokens, delete.
 */

const config = { apiKey: "k", authDomain: "qualityspend.firebaseapp.com", projectId: "qualityspend", appId: "1:2:web:3" };
const err = (code: string) => Object.assign(new Error(code), { code });

function fakeSdk(user: { uid: string; getIdToken: (f?: boolean) => Promise<string> } | null = null) {
  const auth = {
    currentUser: user as unknown,
    authStateReady: vi.fn(async () => undefined),
  };
  class GoogleAuthProvider {
    providerId = "google.com";
  }
  class OAuthProvider {
    scopes: string[] = [];
    constructor(readonly providerId: string) {}
    addScope(s: string) {
      this.scopes.push(s);
      return this;
    }
  }
  const sdk = {
    initializeApp: vi.fn((o: unknown) => ({ name: "[DEFAULT]", options: o })),
    initializeAuth: vi.fn(() => auth),
    browserLocalPersistence: { type: "LOCAL" },
    browserPopupRedirectResolver: { resolver: true },
    onAuthStateChanged: vi.fn((_a: unknown, cb: (u: unknown) => void) => {
      cb(auth.currentUser);
      return () => undefined;
    }),
    signInWithPopup: vi.fn(async () => ({ user })),
    signInWithRedirect: vi.fn(async () => undefined as never),
    getRedirectResult: vi.fn(async () => null),
    GoogleAuthProvider,
    OAuthProvider,
    sendSignInLinkToEmail: vi.fn(async () => undefined),
    isSignInWithEmailLink: vi.fn((_a: unknown, url: string) => url.includes("oobCode=")),
    signInWithEmailLink: vi.fn(async () => ({ user })),
    signOut: vi.fn(async () => undefined),
    deleteUser: vi.fn(async () => undefined),
  };
  return { sdk, auth, asSdk: sdk as unknown as FirebaseSdk };
}

beforeEach(() => sessionStorage.clear());

describe("firebaseConfig", () => {
  it("is null unless all four NEXT_PUBLIC_FIREBASE_* are set", () => {
    vi.stubEnv("NEXT_PUBLIC_FIREBASE_API_KEY", "k");
    vi.stubEnv("NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN", "qualityspend.firebaseapp.com");
    vi.stubEnv("NEXT_PUBLIC_FIREBASE_PROJECT_ID", "qualityspend");
    vi.stubEnv("NEXT_PUBLIC_FIREBASE_APP_ID", "");
    expect(firebaseConfig()).toBeNull();
    vi.stubEnv("NEXT_PUBLIC_FIREBASE_APP_ID", "1:2:web:3");
    expect(firebaseConfig()).toEqual(config);
    vi.unstubAllEnvs();
  });
});

describe("createFirebaseIdentity", () => {
  it("loads the SDK only when first used, once, with local persistence and the popup resolver", async () => {
    const { sdk, asSdk } = fakeSdk();
    const load = vi.fn(async () => asSdk);
    const identity = createFirebaseIdentity(config, load);
    expect(load).not.toHaveBeenCalled();
    await identity.isEmailLink("https://x/sign-in/");
    await identity.signOut();
    expect(load).toHaveBeenCalledTimes(1);
    expect(sdk.initializeApp).toHaveBeenCalledWith(config);
    expect(sdk.initializeAuth).toHaveBeenCalledWith(expect.anything(), {
      persistence: sdk.browserLocalPersistence,
      popupRedirectResolver: sdk.browserPopupRedirectResolver,
    });
  });

  it("reports the stored user, and tokens come from it (forced refresh passed through)", async () => {
    const getIdToken = vi.fn(async (force?: boolean) => (force ? "fresh" : "cached"));
    const { auth, asSdk } = fakeSdk({ uid: "u1", getIdToken });
    const identity = createFirebaseIdentity(config, async () => asSdk);
    const seen = await new Promise((resolve) => identity.onUserChanged(resolve));
    expect(seen).toMatchObject({ uid: "u1" });
    expect(await identity.getIdToken(false)).toBe("cached");
    expect(await identity.getIdToken(true)).toBe("fresh");
    expect(auth.authStateReady).toHaveBeenCalled();
    auth.currentUser = null;
    expect(await identity.getIdToken(false)).toBeNull();
  });

  it("Google opens a popup", async () => {
    const { sdk, asSdk } = fakeSdk();
    await createFirebaseIdentity(config, async () => asSdk).signInWithProvider("google");
    expect(sdk.signInWithPopup).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ providerId: "google.com" }));
    expect(sdk.signInWithRedirect).not.toHaveBeenCalled();
  });

  it("Apple asks for email and name", async () => {
    const { sdk, asSdk } = fakeSdk();
    await createFirebaseIdentity(config, async () => asSdk).signInWithProvider("apple");
    expect(sdk.signInWithPopup).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ providerId: "apple.com", scopes: ["email", "name"] }));
  });

  it.each(["auth/popup-blocked", "auth/operation-not-supported-in-this-environment"])("%s falls back to a redirect", async (code) => {
    const { sdk, asSdk } = fakeSdk();
    sdk.signInWithPopup.mockRejectedValueOnce(err(code));
    await createFirebaseIdentity(config, async () => asSdk).signInWithProvider("apple");
    expect(sdk.signInWithRedirect).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ providerId: "apple.com" }));
  });

  it("closing the popup is a silent cancel; other failures say which provider", async () => {
    const { sdk, asSdk } = fakeSdk();
    const identity = createFirebaseIdentity(config, async () => asSdk);
    sdk.signInWithPopup.mockRejectedValueOnce(err("auth/popup-closed-by-user"));
    await expect(identity.signInWithProvider("google")).rejects.toMatchObject({ cancelled: true });
    sdk.signInWithPopup.mockRejectedValueOnce(err("auth/internal-error"));
    await expect(identity.signInWithProvider("apple")).rejects.toMatchObject({ cancelled: false, message: "Couldn't sign in with Apple. Try again." });
    expect(sdk.signInWithRedirect).not.toHaveBeenCalled();
  });

  it("a failed redirect names the provider that started it, once", async () => {
    const { sdk, asSdk } = fakeSdk();
    const identity = createFirebaseIdentity(config, async () => asSdk);
    sdk.signInWithPopup.mockRejectedValueOnce(err("auth/popup-blocked"));
    await identity.signInWithProvider("apple");
    sdk.getRedirectResult.mockRejectedValueOnce(err("auth/internal-error"));
    await expect(identity.completeRedirect()).rejects.toThrow("Couldn't sign in with Apple. Try again.");
    expect(sessionStorage.length).toBe(0);
    await expect(identity.completeRedirect()).resolves.toBeUndefined();
  });

  it("email link: sent with the continue URL, handled in the app; finishing checks the address", async () => {
    const { sdk, asSdk } = fakeSdk();
    const identity = createFirebaseIdentity(config, async () => asSdk);
    await identity.sendEmailLink("matt@example.com", "https://app.example/sign-in/");
    expect(sdk.sendSignInLinkToEmail).toHaveBeenCalledWith(expect.anything(), "matt@example.com", { url: "https://app.example/sign-in/", handleCodeInApp: true });
    expect(await identity.isEmailLink("https://app.example/sign-in/?apiKey=k&oobCode=c&mode=signIn")).toBe(true);
    expect(await identity.isEmailLink("https://app.example/sign-in/")).toBe(false);
    sdk.signInWithEmailLink.mockRejectedValueOnce(err("auth/expired-action-code"));
    await expect(identity.completeEmailLink("matt@example.com", "u")).rejects.toThrow("That link has expired or was already used. Send a new one.");
    sdk.sendSignInLinkToEmail.mockRejectedValueOnce(err("auth/invalid-email"));
    await expect(identity.sendEmailLink("x", "u")).rejects.toThrow("Enter a valid email address.");
  });

  it("deleteUser ignores Firebase refusing (needs a recent sign-in)", async () => {
    const { sdk, asSdk } = fakeSdk({ uid: "u1", getIdToken: async () => "t" });
    sdk.deleteUser.mockRejectedValueOnce(err("auth/requires-recent-login"));
    await expect(createFirebaseIdentity(config, async () => asSdk).deleteUser()).resolves.toBeUndefined();
    expect(sdk.deleteUser).toHaveBeenCalledTimes(1);
  });
});

describe("toSignInError", () => {
  it("maps Firebase codes to Android's words", () => {
    expect(toSignInError(err("auth/network-request-failed"), "google").message).toBe("You're offline. Try again.");
    expect(toSignInError(err("auth/operation-not-allowed"), "apple").message).toBe("Apple sign-in isn't set up yet.");
    expect(toSignInError(err("auth/unauthorized-domain"), "emailSend").message).toBe("Email sign-in isn't set up yet.");
    expect(toSignInError(err("auth/cancelled-popup-request"), "google").cancelled).toBe(true);
    expect(toSignInError(new Error("boom"), "emailSend").message).toBe("Couldn't send the link. Try again.");
    expect(toSignInError(err("auth/invalid-action-code"), "emailLink").message).toBe("That link has expired or was already used. Send a new one.");
    const own = new SignInError("x");
    expect(toSignInError(own, "google")).toBe(own);
  });

  it("checks email addresses like Android", () => {
    expect(isEmailAddress(" matt@example.com ")).toBe(true);
    expect(isEmailAddress("matt@example")).toBe(false);
    expect(isEmailAddress("matt example.com")).toBe(false);
  });
});
