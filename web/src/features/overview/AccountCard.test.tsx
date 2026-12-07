import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, describe, expect, it, vi } from "vitest";
import golden from "../../../test/golden/accounts.json";
import errors from "../../../test/golden/errors.json";
import type { Api, ApiPaths } from "@/api/client";
import { DEFAULT_API_BASE } from "@/config";
import type { Overview } from "@/data/overview";
import { banksExpandedStore } from "@/features/accounts/expandedBanks";
import { PlaidLinkProvider } from "@/features/plaid/PlaidLinkProvider";
import { ToastProvider } from "@/ui";
import { AccountCard } from "./AccountCard";

/**
 * Overview's account card (design/connected-banks/plan.md §2.2): 0 or 1 bank unchanged; 2+ one summary header that
 * opens in place (remembered for Overview only), pinned re-auth rows with Fix (a member: the owner-fixes note), and
 * "Manage banks" always last.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, linkToken: null as null | (() => Promise<{ status: number; body: unknown }>) }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api, useSession: () => ({ session: { api: holder.api } }) }));

type Connection = Overview["connections"][number];
const cases = golden.banksSummary.cases;
const caseNamed = (name: string) => cases.find((c) => c.name === name)!;
const now = new Date(golden.now);

function setup(connections: unknown[], opts: { canFix?: boolean; ownerName?: string | null } = {}) {
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const a = path === "/v1/plaid/link-token" && holder.linkToken ? await holder.linkToken() : { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      return new Response(JSON.stringify(a.body), { status: a.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const ui = (list: unknown[]) => (
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <PlaidLinkProvider>
          <AccountCard connections={list as Connection[]} now={now} canFix={opts.canFix ?? true} ownerName={opts.ownerName ?? null} />
        </PlaidLinkProvider>
      </ToastProvider>
    </QueryClientProvider>
  );
  const r = render(ui(connections));
  return { rerender: (list: unknown[]) => r.rerender(ui(list)) };
}

afterEach(() => {
  localStorage.clear();
  holder.linkToken = null;
});

describe("Overview › account card", () => {
  it("one bank: today's row with its chevron, no summary and no footer", () => {
    setup(caseNamed("one bank").connections);
    const card = screen.getByRole("list", { name: "Bank sync status" });
    expect(within(card).getAllByRole("listitem")).toHaveLength(1);
    expect(within(card).getByText("Connected · synced 2 min ago")).toBeVisible();
    expect(screen.getByRole("link", { name: "Manage BCU Visa Signature ••4417 connection" })).toBeVisible();
    expect(screen.queryByRole("button", { name: /banks connected/ })).toBeNull();
    expect(screen.queryByRole("link", { name: "Manage banks in Accounts" })).toBeNull();
  });

  it("2+ banks, collapsed: the summary, the pinned re-auth row (Needs re-auth only) with Fix, Manage banks", () => {
    const c = caseNamed("1 of 3 re-auth, owner");
    setup(c.connections);
    const toggle = screen.getByRole("button", { name: c.summary!.accessibilityLabel });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    expect(toggle).toHaveAttribute("aria-controls", "banks-list-overview");
    expect(document.getElementById("banks-list-overview")).not.toBeVisible();
    const pinned = screen.getByRole("list", { name: c.summary!.status });
    expect(within(pinned).getByText("Needs re-auth")).toBeVisible();
    expect(within(pinned).getByRole("button", { name: c.summary!.pinned[0]!.fixLabel })).toHaveTextContent("Fix");
    expect(within(pinned).queryByRole("link")).toBeNull();
    expect(screen.getByRole("link", { name: "Manage banks in Accounts" })).toHaveAttribute("href", expect.stringMatching(/^\/accounts\/?$/));
  });

  it("logos: the single row, the pinned re-auth row and every expanded row; a bank without one keeps the icon in the same slot", async () => {
    const one = caseNamed("one bank");
    setup(one.connections);
    const src = (el: ParentNode) => [...el.querySelectorAll("[data-bank-logo]")].map((s) => s.querySelector("img")?.getAttribute("src") ?? null);
    expect(src(screen.getByRole("list", { name: "Bank sync status" }))).toEqual([`${DEFAULT_API_BASE}${one.connections[0]!.logoUrl}`]);
    cleanup();
    const c = caseNamed("1 of 3 re-auth, owner");
    setup(c.connections);
    const sample = c.connections.find((x) => x.id === "item-sample")!;
    expect(src(screen.getByRole("list", { name: c.summary!.status }))).toEqual([`${DEFAULT_API_BASE}${sample.logoUrl}`]);
    await userEvent.setup().click(screen.getByRole("button", { name: c.summary!.accessibilityLabel }));
    const sorted = [...c.connections].sort((a, b) => Number(b.status === "needs_reauth") - Number(a.status === "needs_reauth"));
    expect(src(document.getElementById("banks-list-overview")!)).toEqual(sorted.map((x) => (x.logoUrl ? `${DEFAULT_API_BASE}${x.logoUrl}` : null)));
    expect(src(document.getElementById("banks-list-overview")!)).toContain(null);
  });

  it("opens in place to every bank's row (re-auth first, no pinned repeat), remembered for Overview only", async () => {
    const c = caseNamed("1 of 3 re-auth, owner");
    setup(c.connections);
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: /banks connected/ }));
    expect(screen.getByRole("button", { name: /banks connected/ })).toHaveAttribute("aria-expanded", "true");
    const rows = within(document.getElementById("banks-list-overview")!).getAllByRole("listitem");
    expect(rows.map((r) => r.textContent)).toEqual([
      expect.stringContaining("Checking ••0000"),
      expect.stringContaining("BCU Visa Signature ••4417"),
      expect.stringContaining("Minnesota College Savings Plan"),
    ]);
    expect(screen.queryByRole("list", { name: c.summary!.status })).toBeNull();
    // Plain status rows: no Fix, no chevron link, the name and status read together.
    const list = document.getElementById("banks-list-overview")!;
    expect(within(list).queryByRole("button")).toBeNull();
    expect(within(list).queryByRole("link")).toBeNull();
    expect(rows[0]).toHaveTextContent(/Checking ••0000.*Needs re-auth/);
    expect(screen.getByRole("link", { name: "Manage banks in Accounts" })).toBeVisible();
    expect(banksExpandedStore.isExpanded("overview")).toBe(true);
    expect(banksExpandedStore.isExpanded("accounts")).toBe(false);
  });

  it("Manage banks opens Accounts with its Banks summary expanded", async () => {
    setup(caseNamed("1 of 3 re-auth, owner").connections);
    const link = screen.getByRole("link", { name: "Manage banks in Accounts" });
    link.addEventListener("click", (e) => e.preventDefault());
    expect(banksExpandedStore.isExpanded("accounts")).toBe(false);
    await userEvent.setup().click(link);
    expect(banksExpandedStore.isExpanded("accounts")).toBe(true);
    expect(banksExpandedStore.isExpanded("overview")).toBe(false);
  });

  it("2 → 1 → 2 banks: the single row, then the summary as it was", async () => {
    const c = caseNamed("1 of 3 re-auth, owner");
    const { rerender } = setup(c.connections);
    await userEvent.setup().click(screen.getByRole("button", { name: /banks connected/ }));
    rerender(caseNamed("one bank").connections);
    expect(screen.queryByRole("button", { name: /banks connected/ })).toBeNull();
    rerender(c.connections);
    expect(screen.getByRole("button", { name: /banks connected/ })).toHaveAttribute("aria-expanded", "true");
  });

  it("a member: no Fix, the plural note once", () => {
    const c = caseNamed("2 of 3 re-auth, member");
    setup(c.connections, { canFix: false, ownerName: "Matt" });
    expect(within(screen.getByRole("list", { name: c.summary!.status })).getAllByRole("listitem")).toHaveLength(2);
    expect(screen.queryByRole("button", { name: /^Fix/ })).toBeNull();
    expect(screen.getAllByText("Matt can reconnect them in Accounts.")).toHaveLength(1);
  });

  it("a member with one bank to fix: the singular note", () => {
    setup(caseNamed("1 of 3 re-auth, member").connections, { canFix: false, ownerName: "Matt" });
    expect(screen.getByText("Matt can reconnect it in Accounts.")).toBeVisible();
  });

  it("Fix whose link token fails: \"Opening Plaid…\", then the error's message; Fix and the row stay", async () => {
    const c = caseNamed("1 of 3 re-auth, owner");
    let answer!: (a: { status: number; body: unknown }) => void;
    holder.linkToken = () => new Promise((r) => (answer = r));
    setup(c.connections);
    const fix = c.summary!.pinned[0]!.fixLabel;
    await userEvent.setup().click(screen.getByRole("button", { name: fix }));
    expect(screen.getByRole("button", { name: fix })).toHaveTextContent("Opening Plaid…");
    await act(async () => answer({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    expect(await screen.findByText(errors.cases.find((e) => e.code === "internal")!.expected.message)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: fix })).toHaveTextContent("Fix");
  });
});
