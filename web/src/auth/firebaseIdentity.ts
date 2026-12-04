import type { FirebaseApp, FirebaseOptions } from "firebase/app";
import type * as FirebaseAuth from "firebase/auth";
import { POPUP_FALLBACK_CODES, toSignInError, type Identity, type IdentityUser, type ProviderId } from "./identity";

/**
 * Firebase web sign-in (PLAN §6): Google and Apple in a popup with a redirect fallback, email link, and
 * `browserLocalPersistence` (Firebase keeps its refresh token in IndexedDB; we store no token). The SDK loads on first
 * use, so a build without Firebase config never downloads it.
 */

/** NEXT_PUBLIC_FIREBASE_*; null when any is missing (the Google/Apple/email buttons are hidden then). */
export function firebaseConfig(): FirebaseOptions | null {
  // Spelled out (not a loop over names) so Next inlines each value at build time.
  const apiKey = process.env.NEXT_PUBLIC_FIREBASE_API_KEY;
  const authDomain = process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN;
  const projectId = process.env.NEXT_PUBLIC_FIREBASE_PROJECT_ID;
  const appId = process.env.NEXT_PUBLIC_FIREBASE_APP_ID;
  if (!apiKey || !authDomain || !projectId || !appId) return null;
  return { apiKey, authDomain, projectId, appId };
}

/** The parts of `firebase/app` + `firebase/auth` used here (a fake in tests). */
export type FirebaseSdk = Pick<
  typeof FirebaseAuth,
  | "initializeAuth"
  | "browserLocalPersistence"
  | "browserPopupRedirectResolver"
  | "onAuthStateChanged"
  | "signInWithPopup"
  | "signInWithRedirect"
  | "getRedirectResult"
  | "GoogleAuthProvider"
  | "OAuthProvider"
  | "sendSignInLinkToEmail"
  | "isSignInWithEmailLink"
  | "signInWithEmailLink"
  | "signOut"
  | "deleteUser"
> & { initializeApp: (options: FirebaseOptions) => FirebaseApp };

async function loadSdk(): Promise<FirebaseSdk> {
  const [app, auth] = await Promise.all([import("firebase/app"), import("firebase/auth")]);
  return { ...auth, initializeApp: (o) => app.initializeApp(o) };
}

/** Which button started a redirect sign-in, so a failure on the way back names it (this tab only). */
const REDIRECT_KEY = "qs.signInRedirect";

function rememberRedirect(id: ProviderId) {
  try {
    sessionStorage.setItem(REDIRECT_KEY, id);
  } catch {
    // Storage unavailable: a failure then says "Google".
  }
}

function takeRedirect(): ProviderId | null {
  try {
    const id = sessionStorage.getItem(REDIRECT_KEY);
    sessionStorage.removeItem(REDIRECT_KEY);
    return id === "google" || id === "apple" ? id : null;
  } catch {
    return null;
  }
}

function toUser(u: FirebaseAuth.User): IdentityUser {
  return { uid: u.uid, email: u.email, displayName: u.displayName };
}

export function createFirebaseIdentity(config: FirebaseOptions, load: () => Promise<FirebaseSdk> = loadSdk): Identity {
  let ready: Promise<{ sdk: FirebaseSdk; auth: FirebaseAuth.Auth }> | null = null;
  const get = () => {
    ready ??= load().then((sdk) => {
      const auth = sdk.initializeAuth(sdk.initializeApp(config), {
        persistence: sdk.browserLocalPersistence,
        popupRedirectResolver: sdk.browserPopupRedirectResolver,
      });
      return { sdk, auth };
    });
    return ready;
  };

  const provider = (sdk: FirebaseSdk, id: ProviderId): FirebaseAuth.AuthProvider => {
    if (id === "google") return new sdk.GoogleAuthProvider();
    const apple = new sdk.OAuthProvider("apple.com");
    apple.addScope("email");
    apple.addScope("name");
    return apple;
  };

  return {
    onUserChanged(callback) {
      let unsubscribe: (() => void) | null = null;
      let stopped = false;
      void get().then(({ sdk, auth }) => {
        if (stopped) return;
        unsubscribe = sdk.onAuthStateChanged(auth, (u) => callback(u ? toUser(u) : null));
      });
      return () => {
        stopped = true;
        unsubscribe?.();
      };
    },

    async getIdToken(forceRefresh) {
      const { auth } = await get();
      await auth.authStateReady();
      return auth.currentUser ? auth.currentUser.getIdToken(forceRefresh) : null;
    },

    async signInWithProvider(id) {
      const { sdk, auth } = await get();
      try {
        await sdk.signInWithPopup(auth, provider(sdk, id));
      } catch (e) {
        const code = (e as { code?: unknown }).code;
        if (typeof code === "string" && POPUP_FALLBACK_CODES.includes(code)) {
          try {
            rememberRedirect(id);
            await sdk.signInWithRedirect(auth, provider(sdk, id));
          } catch (redirectError) {
            throw toSignInError(redirectError, id);
          }
          return;
        }
        throw toSignInError(e, id);
      }
    },

    async completeRedirect() {
      const { sdk, auth } = await get();
      try {
        await sdk.getRedirectResult(auth);
      } catch (e) {
        throw toSignInError(e, takeRedirect() ?? "google");
      } finally {
        takeRedirect();
      }
    },

    async sendEmailLink(email, continueUrl) {
      const { sdk, auth } = await get();
      try {
        await sdk.sendSignInLinkToEmail(auth, email, { url: continueUrl, handleCodeInApp: true });
      } catch (e) {
        throw toSignInError(e, "emailSend");
      }
    },

    async isEmailLink(url) {
      const { sdk, auth } = await get();
      return sdk.isSignInWithEmailLink(auth, url);
    },

    async completeEmailLink(email, url) {
      const { sdk, auth } = await get();
      try {
        await sdk.signInWithEmailLink(auth, email, url);
      } catch (e) {
        throw toSignInError(e, "emailLink");
      }
    },

    async signOut() {
      const { sdk, auth } = await get();
      await sdk.signOut(auth);
    },

    async deleteUser() {
      const { sdk, auth } = await get();
      // Firebase only allows this shortly after a sign-in; when it refuses, the server's deleted-account marker still
      // signs out every device holding an older token (Android ignores the failure the same way).
      if (auth.currentUser) await sdk.deleteUser(auth.currentUser).catch(() => undefined);
    },
  };
}
