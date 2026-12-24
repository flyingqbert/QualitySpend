import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import meFixture from "../../test/fixtures/me.json";
import meMember from "../../test/fixtures/me-member.json";
import type { Api, ApiPaths } from "@/api/client";
import { accountKeys, useMe } from "@/data/account";
import { WELCOME_TEXT, welcomePages } from "@/display";
import { ToastProvider } from "@/ui";
import { useWelcome, WelcomeHost } from "./WelcomeHost";

/**
 * Getting started on the web (design/onboarding/plan.md §1.1–§1.4, §8): opens by itself once `me` says it's due, four
 * pages with Skip / × / Got it; "seen" (`welcome_web`) is pending in localStorage before its one PUT, at the last page or
 * the first way out; a phone's `welcome` suppresses it; a replay never PUTs; §7.1's answers.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, path: "/", plaidBusy: false }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api, useSession: () => ({}) }));
vi.mock("next/navigation", () => ({ usePathname: () => holder.path, useRouter: () => ({ push: vi.fn(), replace: vi.fn() }) }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ busy: holder.plaidBusy, preparing: null }) }));

type Me = Omit<typeof meFixture, "seenGuides" | "familyOwnerName"> & { seenGuides: string[] | null; familyOwnerName: string | null };
type Sent = { method: string; path: string };

function setup(o: { me?: Partial<Me>; guide?: number; strict?: boolean } = {}) {
  const sent: Sent[] = [];
  const me = { ...meFixture, seenGuides: [] as string[] | null, ...o.me };
  const reply = { guide: o.guide ?? 204 };
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      sent.push({ method: req.method, path });
      if (path === "/v1/me") return Response.json(me);
      if (path.startsWith("/v1/me/guides/")) {
        if (reply.guide === 204) return new Response(null, { status: 204 });
        const code = reply.guide === 400 ? "bad_request" : "internal";
        return Response.json({ code, message: "no", field: null }, { status: reply.guide });
      }
      return Response.json({ code: "not_found", message: "Not found", field: null }, { status: 404 });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  let replay: () => void = () => undefined;
  let busy = false;
  function Page() {
    useMe();
    const w = useWelcome();
    replay = w.replay;
    busy = w.busy;
    return <p>Overview</p>;
  }
  const view = render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <WelcomeHost>
          <Page />
        </WelcomeHost>
      </ToastProvider>
    </QueryClientProvider>,
    { reactStrictMode: o.strict ?? false },
  );
  return {
    sent, qc, reply, view, user: userEvent.setup(),
    puts: () => sent.filter((s) => s.method === "PUT").map((s) => s.path),
    replay: () => act(() => replay()),
    busy: () => busy,
    pending: () => JSON.parse(localStorage.getItem(`pending_guides_${me.userId}`) ?? "[]") as string[],
  };
}

const sheet = () => screen.findByRole("dialog", { name: WELCOME_TEXT.title });
const settle = () => act(() => new Promise((r) => setTimeout(r, 0)));
const next = async (user: ReturnType<typeof userEvent.setup>) => {
  // GuideSheet ignores Next for 300 ms after a page change (double-click guard).
  await act(() => new Promise((r) => setTimeout(r, 320)));
  await user.click(screen.getByRole("button", { name: WELCOME_TEXT.next }));
};

beforeEach(() => {
  localStorage.clear();
  holder.path = "/";
  holder.plaidBusy = false;
});
afterEach(() => localStorage.clear());

describe("Getting started (web)", () => {
  it("opens by itself on four pages; Skip (spoken Skip getting started) closes and writes welcome_web once, pending first", async () => {
    const t = setup();
    const dialog = await sheet();
    expect(dialog).toHaveTextContent("1 of 4");
    expect(screen.getByRole("heading", { name: "Link your bank once" })).toBeVisible();
    expect(screen.getByText(WELCOME_TEXT.bankJoinHelper)).toBeVisible();
    expect(t.busy()).toBe(true);
    const skip = screen.getByRole("button", { name: WELCOME_TEXT.skipSpoken });
    expect(skip).toHaveTextContent(WELCOME_TEXT.skip);
    // Skip sits in place of ×.
    expect(screen.queryByRole("button", { name: WELCOME_TEXT.closeSpoken })).toBeNull();
    await t.user.click(skip);
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(t.qc.getQueryData<Me>(accountKeys.me)?.seenGuides).toEqual(["welcome_web"]);
    await settle();
    expect(t.puts()).toEqual(["/v1/me/guides/welcome_web"]);
    expect(t.pending()).toEqual([]);
    expect(t.busy()).toBe(false);
  });

  it("writes seen when page 4 opens (×, Back and Got it there), and Got it doesn't write again", async () => {
    const t = setup({ guide: 500 });
    await sheet();
    for (let i = 0; i < 3; i++) await next(t.user);
    expect(screen.getByRole("dialog")).toHaveTextContent("4 of 4");
    expect(screen.getByText(WELCOME_TEXT.webAlertsHelper)).toBeVisible();
    expect(screen.getByRole("button", { name: WELCOME_TEXT.closeSpoken })).toBeVisible();
    expect(screen.getByRole("button", { name: WELCOME_TEXT.back })).toBeVisible();
    expect(screen.queryByRole("button", { name: WELCOME_TEXT.skipSpoken })).toBeNull();
    await settle();
    // The 500 keeps it pending; it's already seen here.
    expect(t.puts()).toEqual(["/v1/me/guides/welcome_web"]);
    expect(t.pending()).toEqual(["welcome_web"]);
    await act(() => new Promise((r) => setTimeout(r, 320)));
    await t.user.click(screen.getByRole("button", { name: WELCOME_TEXT.gotIt }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await settle();
    expect(t.puts()).toHaveLength(1);
  });

  it("Esc leaves and writes it", async () => {
    const t = setup();
    await sheet();
    await t.user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await settle();
    expect(t.puts()).toEqual(["/v1/me/guides/welcome_web"]);
  });

  it.each([
    ["a phone's welcome covers the web", { seenGuides: ["welcome"] }],
    ["seen on the web", { seenGuides: ["bills", "welcome_web"] }],
    ["an older server (seenGuides null)", { seenGuides: null }],
  ])("doesn't open: %s", async (_, me) => {
    const t = setup({ me });
    await waitFor(() => expect(t.sent.some((s) => s.path === "/v1/me")).toBe(true));
    await settle();
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(t.puts()).toEqual([]);
  });

  it("doesn't open while the Join a family page or Plaid Link is under way", async () => {
    holder.path = "/join/";
    const t = setup();
    await waitFor(() => expect(t.qc.getQueryData(accountKeys.me)).toBeDefined());
    await settle();
    expect(screen.queryByRole("dialog")).toBeNull();
    t.view.unmount();
    holder.path = "/";
    holder.plaidBusy = true;
    const u = setup();
    await waitFor(() => expect(u.qc.getQueryData(accountKeys.me)).toBeDefined());
    await settle();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("pending on this browser: doesn't open, and is sent again when me loads; a 400 (older server) clears it", async () => {
    localStorage.setItem("pending_guides_user-matt", JSON.stringify(["welcome_web"]));
    const t = setup({ guide: 400 });
    await waitFor(() => expect(t.puts()).toEqual(["/v1/me/guides/welcome_web"]));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(t.qc.getQueryData<Me>(accountKeys.me)?.seenGuides).toEqual(["welcome_web"]);
    await waitFor(() => expect(t.pending()).toEqual([]));
  });

  it("a member's first page names the owner", async () => {
    setup({ me: { ...meMember, seenGuides: [] } });
    await sheet();
    const title = welcomePages(false, false, meMember.familyOwnerName, "web")[0]!.title;
    expect(screen.getByRole("heading", { name: title })).toBeVisible();
  });

  it("under Strict Mode it opens once and Skip writes once", async () => {
    const t = setup({ strict: true });
    await sheet();
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    await t.user.click(screen.getByRole("button", { name: WELCOME_TEXT.skipSpoken }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await settle();
    expect(t.puts()).toEqual(["/v1/me/guides/welcome_web"]);
  });

  it("closes without writing when someone else signs in while it's open", async () => {
    const t = setup();
    await sheet();
    await act(() => t.qc.setQueryData(accountKeys.me, { ...meFixture, userId: "someone-else", seenGuides: ["welcome_web"] }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await settle();
    expect(t.puts()).toEqual([]);
    expect(localStorage.getItem("pending_guides_someone-else")).toBeNull();
    expect(t.pending()).toEqual([]);
  });

  it("a replay opens at page 1 and never PUTs, also through the last page", async () => {
    const t = setup({ me: { seenGuides: ["welcome_web"] } });
    await waitFor(() => expect(t.qc.getQueryData(accountKeys.me)).toBeDefined());
    await t.replay();
    expect(await sheet()).toHaveTextContent("1 of 4");
    for (let i = 0; i < 3; i++) await next(t.user);
    await t.user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await settle();
    expect(t.puts()).toEqual([]);
    expect(t.pending()).toEqual([]);
  });
});
