import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import devices from "../../../test/fixtures/devices.json";
import me from "../../../test/fixtures/me.json";
import type { Api, ApiPaths } from "@/api/client";
import { ToastProvider } from "@/ui";
import { Devices } from "./AccountsScreen";

/**
 * Signed-in devices (design/signed-in-devices/grouping.md §2–§6): this device pinned, platform groups collapsed with
 * aria-expanded, scoped Sign out labels, the bulk confirms' copy, the request bodies, the server's count in the toast,
 * rollback with `.message`, and a device already gone counting as signed out.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api, useSession: () => ({ endSession: vi.fn() }) }));

interface Sent {
  method: string;
  path: string;
  body: string;
  contentType: string | null;
}

type Reply = { status: number; body: unknown } | undefined;

function setup(override: (s: Sent) => Reply = () => undefined) {
  const sent: Sent[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const s: Sent = { method: req.method, path: new URL(req.url).pathname, body: await req.text(), contentType: req.headers.get("content-type") };
      sent.push(s);
      const r =
        override(s) ??
        (s.path === "/v1/devices" ? { status: 200, body: devices } : s.path === "/v1/me" ? { status: 200, body: me } : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(JSON.stringify(r.body), { status: r.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <Devices />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { sent, user: userEvent.setup() };
}

const list = () => screen.getByRole("list", { name: "Signed-in devices" });
const dialog = (name: string) => screen.getByRole("alertdialog", { name });
const gets = (sent: Sent[]) => sent.filter((s) => s.method === "GET" && s.path === "/v1/devices").length;

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-28T21:00:00Z"));
});
afterEach(() => vi.useRealTimers());

describe("Signed-in devices", () => {
  it("pins this device and folds 2+ per platform into collapsed groups", async () => {
    const { user } = setup();
    await screen.findByText("This device · active now");
    const rows = within(list()).getAllByRole("listitem").filter((li) => li.parentElement === list());
    expect(rows.map((li) => li.querySelector("span, button")?.textContent)).toEqual(["Chrome on MacThis device · active now", "Android2 devices · active now", "iPhoneiOS · active 3 hours ago", "Web3 browsers · last active 3 days ago"]);
    // This device has no Sign out of its own (that's "Sign out of this device").
    expect(screen.queryByRole("button", { name: "Sign out Chrome on Mac" })).toBeNull();
    expect(screen.getByRole("button", { name: "Sign out iPhone" })).toBeVisible();
    expect(screen.getByText("Devices unused for 60 days sign out on their own.")).toBeVisible();
    expect(screen.getByRole("button", { name: "Sign out all other devices" })).toBeVisible();

    const web = screen.getByRole("button", { name: /^Web/ });
    expect(web).toHaveAttribute("aria-expanded", "false");
    const panel = document.getElementById(web.getAttribute("aria-controls")!)!;
    expect(panel).not.toBeVisible();

    await user.click(web);
    expect(web).toHaveAttribute("aria-expanded", "true");
    expect(panel).toBeVisible();
    // Duplicate names are told apart by their activity.
    expect(within(panel).getAllByRole("button").map((b) => b.getAttribute("aria-label") ?? b.textContent)).toEqual([
      "Sign out Safari on iPhone, active 3 days ago",
      "Sign out Chrome on Mac, active 12 days ago",
      "Sign out Firefox on Windows, active 41 days ago",
      "Sign out all 3 browsers",
    ]);
    await user.click(web);
    expect(web).toHaveAttribute("aria-expanded", "false");
  });

  it("signs a platform out with {platform}, says the server's count, and refreshes", async () => {
    const { sent, user } = setup((s) => (s.method === "POST" ? { status: 200, body: { signedOut: 2 } } : undefined));
    await user.click(await screen.findByRole("button", { name: /^Web/ }));
    await user.click(screen.getByRole("button", { name: "Sign out all 3 browsers" }));
    const d = dialog("Sign out 3 browsers?");
    expect(d).toHaveTextContent("They'll need to sign in again. This device stays signed in.");
    const before = gets(sent);
    await user.click(within(d).getByRole("button", { name: "Sign out" }));

    expect(await screen.findByText("2 browsers signed out.")).toBeInTheDocument();
    const post = sent.find((s) => s.method === "POST")!;
    expect(post).toMatchObject({ path: "/v1/devices/sign-out-others", body: '{"platform":"web"}', contentType: "application/json" });
    await waitFor(() => expect(gets(sent)).toBeGreaterThan(before));
  });

  it("signs every other device out with no body", async () => {
    const { sent, user } = setup((s) => (s.method === "POST" ? { status: 200, body: { signedOut: 0 } } : undefined));
    await user.click(await screen.findByRole("button", { name: "Sign out all other devices" }));
    const d = dialog("Sign out 6 other devices?");
    expect(d).toHaveTextContent("Each will need to sign in again. This device stays signed in. Your bank stays linked.");
    await user.click(within(d).getByRole("button", { name: "Sign out" }));

    expect(await screen.findByText("Those devices were already signed out.")).toBeInTheDocument();
    expect(sent.find((s) => s.method === "POST")).toMatchObject({ path: "/v1/devices/sign-out-others", body: "", contentType: null });
  });

  it("puts the rows back and shows the save message when the server says no", async () => {
    const { user } = setup((s) => (s.method === "POST" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined));
    await user.click(await screen.findByRole("button", { name: "Sign out all other devices" }));
    await user.click(within(dialog("Sign out 6 other devices?")).getByRole("button", { name: "Sign out" }));

    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Sign out iPhone" })).toBeVisible();
    expect(screen.getByRole("button", { name: /^Android/ })).toBeVisible();
  });

  it("a device already gone (404) counts as signed out, then the list refreshes", async () => {
    const { sent, user } = setup();
    await user.click(await screen.findByRole("button", { name: "Sign out iPhone" }));
    const d = dialog("Sign out iPhone?");
    expect(d).toHaveTextContent("It will need to sign in again. Nothing else changes.");
    const before = gets(sent);
    await user.click(within(d).getByRole("button", { name: "Sign out" }));

    expect(await screen.findByText("iPhone is signed out.")).toBeInTheDocument();
    expect(sent.some((s) => s.method === "DELETE" && s.path === "/v1/devices/device-iphone")).toBe(true);
    await waitFor(() => expect(gets(sent)).toBeGreaterThan(before));
  });
});
