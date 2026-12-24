import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import meFixture from "../../../test/fixtures/me.json";
import type { Api, ApiPaths } from "@/api/client";
import { DEV_OPTIONS_TEXT, WELCOME_TEXT, BILLS_GUIDE_TITLE } from "@/display";
import { WelcomeHost } from "@/shell/WelcomeHost";
import { ToastProvider } from "@/ui";
import { Settings, VersionLine } from "./AccountsScreen";
import { DeveloperOptionsScreen } from "./DeveloperOptionsScreen";
import { DEV_OPTIONS_KEY } from "./devOptions";

/**
 * Accounts › Developer options (design/onboarding/plan.md §9) on a production build (vitest has no
 * NEXT_PUBLIC_DEV_AUTH): the version line's 7 clicks, each within 2 s, with the countdown; the row; the opt-in kept per
 * browser; the screen's Show developer options switch; and both Show rows replaying without a PUT.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, router: { push: vi.fn(), replace: vi.fn() } }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api, useSession: () => ({ session: null }) }));
vi.mock("next/navigation", () => ({ usePathname: () => "/accounts/", useRouter: () => holder.router }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ busy: false, preparing: null }) }));

let clock = 0;
function setup(ui: "accounts" | "developer") {
  const sent: { method: string; path: string }[] = [];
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
      if (path === "/v1/me") return Response.json({ ...meFixture, seenGuides: ["bills", "welcome", "welcome_web"] });
      return Response.json({ code: "not_found", message: "Not found", field: null }, { status: 404 });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const view = render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <WelcomeHost>
          {ui === "accounts" ? (
            <>
              <Settings />
              <VersionLine />
            </>
          ) : (
            <DeveloperOptionsScreen />
          )}
        </WelcomeHost>
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { sent, view, user: userEvent.setup(), puts: () => sent.filter((s) => s.method === "PUT") };
}

const version = () => screen.getByText(/^Version /);
const row = () => screen.queryByRole("link", { name: DEV_OPTIONS_TEXT.title });
/** One click on the version line, [gap] ms after the last. */
const tap = async (user: ReturnType<typeof userEvent.setup>, gap = 500) => {
  clock += gap;
  await user.click(version());
};

beforeEach(() => {
  localStorage.clear();
  clock = 10_000;
  vi.spyOn(performance, "now").mockImplementation(() => clock);
  holder.router.push.mockClear();
  holder.router.replace.mockClear();
});
afterEach(() => {
  vi.restoreAllMocks();
  localStorage.clear();
});

describe("the version line's opt-in (production)", () => {
  it("6 clicks don't; a 2.1 s gap starts again; 7 within 2 s turn it on, with the countdown from the 4th", async () => {
    const { user } = setup("accounts");
    expect(screen.getByRole("button", { name: WELCOME_TEXT.accountsRow })).toBeVisible();
    expect(row()).toBeNull();
    for (let i = 0; i < 6; i++) await tap(user, 2_000);
    expect(screen.getByText("1 more tap")).toBeVisible();
    expect(row()).toBeNull();
    await tap(user, 2_100);
    expect(row()).toBeNull();
    for (let i = 0; i < 4; i++) await tap(user);
    expect(screen.getByText("2 more taps")).toBeVisible();
    await tap(user);
    expect(row()).toBeNull();
    await tap(user);
    expect(await screen.findByText(DEV_OPTIONS_TEXT.turnedOn)).toBeVisible();
    expect(row()?.getAttribute("href")).toMatch(/^\/accounts\/developer\/?$/);
    expect(localStorage.getItem(DEV_OPTIONS_KEY)).toBe("1");
    await tap(user);
    expect(await screen.findByText(DEV_OPTIONS_TEXT.alreadyOn)).toBeVisible();
  });

  it("is per browser, not per person: kept after a sign-out (a new session) and for someone else", async () => {
    localStorage.setItem(DEV_OPTIONS_KEY, "1");
    setup("accounts");
    expect(row()).toBeVisible();
  });

  it("leaving Accounts starts the count again", async () => {
    const a = setup("accounts");
    for (let i = 0; i < 6; i++) await tap(a.user);
    a.view.unmount();
    const b = setup("accounts");
    await tap(b.user);
    expect(row()).toBeNull();
    expect(screen.queryByText(DEV_OPTIONS_TEXT.turnedOn)).toBeNull();
  });
});

describe("the Developer options screen (production, opted in)", () => {
  beforeEach(() => localStorage.setItem(DEV_OPTIONS_KEY, "1"));

  it("Show Getting started and Show How to use Bills replay without a PUT", async () => {
    const t = setup("developer");
    expect(screen.getByRole("heading", { level: 1, name: DEV_OPTIONS_TEXT.title })).toBeVisible();
    expect(screen.getByText(DEV_OPTIONS_TEXT.walkthroughsHelper)).toBeVisible();
    // No dev tools on a production build.
    expect(screen.queryByRole("heading", { name: DEV_OPTIONS_TEXT.debugBuild })).toBeNull();
    await waitFor(() => expect(t.sent.some((s) => s.path === "/v1/me")).toBe(true));
    await t.user.click(screen.getByRole("button", { name: DEV_OPTIONS_TEXT.showWelcome }));
    expect(await screen.findByRole("dialog", { name: WELCOME_TEXT.title })).toHaveTextContent("1 of 4");
    await t.user.click(screen.getByRole("button", { name: WELCOME_TEXT.skipSpoken }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await t.user.click(screen.getByRole("button", { name: DEV_OPTIONS_TEXT.showBillsGuide }));
    expect(await screen.findByRole("dialog", { name: BILLS_GUIDE_TITLE })).toBeVisible();
    await t.user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await act(() => new Promise((r) => setTimeout(r, 0)));
    expect(t.puts()).toEqual([]);
    expect(Object.keys(localStorage).filter((k) => k.startsWith("pending_guides_"))).toEqual([]);
  });

  it("Show developer options off: the opt-in is gone and it goes back to Accounts", async () => {
    const t = setup("developer");
    const on = screen.getByRole("switch", { name: DEV_OPTIONS_TEXT.showSwitch });
    expect(on).toBeChecked();
    expect(holder.router.replace).not.toHaveBeenCalled();
    await t.user.click(on);
    expect(localStorage.getItem(DEV_OPTIONS_KEY)).toBeNull();
    await waitFor(() => expect(holder.router.replace).toHaveBeenCalledWith("/accounts/"));
  });

  it("without the opt-in, the screen goes back to Accounts", async () => {
    localStorage.clear();
    setup("developer");
    await waitFor(() => expect(holder.router.replace).toHaveBeenCalledWith("/accounts/"));
  });
});
