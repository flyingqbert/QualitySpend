import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fakeIdentity } from "../../test/fakeIdentity";
import { fromCode } from "@/api/errors";
import { SessionProvider, useSession } from "./SessionProvider";

/**
 * The session over an injected identity provider (PLAN §6): a Firebase user opens a session whose requests carry the
 * ID token; a terminal code from the API (device_signed_out, account_deleted) ends it once: queries cancelled and
 * cleared, sessionStorage cleared, the identity signed out, and one trip to /sign-in/?reason=….
 */

const router = vi.hoisted(() => ({ replace: vi.fn(), push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router }));

let captured: ReturnType<typeof useSession> | null = null;
function Probe() {
  captured = useSession();
  return <p>status: {captured.status}</p>;
}

async function setup(identity: ReturnType<typeof fakeIdentity>["identity"] | null) {
  const qc = new QueryClient();
  // Async act: the provider's first answer (a microtask, like Firebase's) lands inside it.
  await act(async () => {
    render(
    <QueryClientProvider client={qc}>
      <SessionProvider identity={identity}>
        <Probe />
      </SessionProvider>
    </QueryClientProvider>,
    );
  });
  return qc;
}

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

beforeEach(() => {
  router.replace.mockClear();
  captured = null;
  sessionStorage.clear();
});
afterEach(() => vi.unstubAllGlobals());

describe("SessionProvider with an identity provider", () => {
  it("no provider and no dev user: signed out, with no sign-in options", async () => {
    await setup(null);
    await screen.findByText("status: signedOut");
    expect(captured!.identity).toBeNull();
  });

  it("stays loading until the provider knows the stored user, then signs in with its token", async () => {
    const fake = fakeIdentity({ uid: "u1", email: "matt@example.com", displayName: "Matt" });
    const fetch = vi.fn<(r: Request) => Promise<Response>>(async () => json(200, { userId: "u1" }));
    vi.stubGlobal("fetch", fetch);
    let release!: () => void;
    fake.identity.onUserChanged.mockImplementationOnce((cb) => {
      void new Promise<void>((r) => (release = r)).then(() => cb({ uid: "u1", email: "matt@example.com", displayName: "Matt" }));
      return () => undefined;
    });
    await setup(fake.identity);
    expect(screen.getByText("status: loading")).toBeInTheDocument();
    await act(async () => release());
    expect(screen.getByText("status: signedIn")).toBeInTheDocument();
    expect(captured!.session!.devUser).toBeNull();
    await act(() => captured!.session!.api.GET("/v1/me"));
    expect(fetch.mock.calls[0]![0].headers.get("authorization")).toBe("Bearer id-token");
  });

  it("signing in from Sign in opens the session; signing out elsewhere (another tab) ends it", async () => {
    const fake = fakeIdentity();
    await setup(fake.identity);
    await screen.findByText("status: signedOut");
    await act(() => fake.identity.signInWithProvider("google"));
    await screen.findByText("status: signedIn");
    act(() => fake.set(null));
    await screen.findByText("status: signedOut");
    expect(router.replace).toHaveBeenCalledWith("/sign-in/");
  });

  it.each(["device_signed_out", "account_deleted", "not_invited"] as const)("terminal %s: clears everything, signs out once, goes to Sign in with the reason", async (code) => {
    const fake = fakeIdentity({ uid: "u1", email: null, displayName: null });
    vi.stubGlobal("fetch", vi.fn(async () => json(code === "not_invited" ? 403 : 401, { code, message: "gone", field: null })));
    const qc = await setup(fake.identity);
    await screen.findByText("status: signedIn");
    qc.setQueryData(["me"], { userId: "u1" });
    sessionStorage.setItem("qs.plaid.link", "x");

    const api = captured!.session!.api;
    await act(() => Promise.all([api.GET("/v1/me"), api.GET("/v1/devices")]));

    await screen.findByText("status: signedOut");
    expect(fake.identity.getIdToken).not.toHaveBeenCalledWith(true);
    expect(fake.identity.signOut).toHaveBeenCalledTimes(1);
    expect(qc.getQueryData(["me"])).toBeUndefined();
    expect(sessionStorage.length).toBe(0);
    expect(router.replace).toHaveBeenCalledTimes(1);
    expect(router.replace).toHaveBeenCalledWith(`/sign-in/?reason=${code}`);
    expect(captured!.ended).toBe(true);
  });

  it("endSession(null) (Sign out) goes to Sign in without a reason", async () => {
    const fake = fakeIdentity({ uid: "u1", email: null, displayName: null });
    await setup(fake.identity);
    await screen.findByText("status: signedIn");
    act(() => captured!.endSession(null));
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/sign-in/"));
    expect(fake.identity.signOut).toHaveBeenCalledTimes(1);
  });

  it("the reason in the URL is the AppError kind", async () => {
    const fake = fakeIdentity({ uid: "u1", email: null, displayName: null });
    await setup(fake.identity);
    await screen.findByText("status: signedIn");
    act(() => captured!.endSession(fromCode(401, "account_deleted", null)));
    expect(router.replace).toHaveBeenCalledWith("/sign-in/?reason=account_deleted");
  });
});
