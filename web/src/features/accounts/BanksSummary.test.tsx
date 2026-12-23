import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import familyMember from "../../../test/fixtures/family-member.json";
import familySolo from "../../../test/fixtures/family-solo.json";
import me from "../../../test/fixtures/me.json";
import meMember from "../../../test/fixtures/me-member.json";
import golden from "../../../test/golden/accounts.json";
import errors from "../../../test/golden/errors.json";
import type { Api, ApiPaths } from "@/api/client";
import { DEFAULT_API_BASE } from "@/config";
import type { Connection } from "@/data/connections";
import { PlaidLinkProvider } from "@/features/plaid/PlaidLinkProvider";
import { ToastProvider } from "@/ui";
import { Banks } from "./Banks";
import { banksExpandedStore } from "./expandedBanks";

/**
 * Accounts' Banks with 2+ connections (design/connected-banks/plan.md): one summary card, collapsed by default and
 * remembered per screen; pinned re-auth rows with their own Fix; Sync all banks under the header, Sync now only in the expanded bodies; a member's note;
 * 1 ↔ 2 banks swaps layouts keeping the flag; a failed Fix says why and keeps the row.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api, useSession: () => ({ session: { api: holder.api } }) }));

const cases = golden.banksSummary.cases;
const reauthOne = cases.find((c) => c.name === "1 of 3 re-auth, owner")!;
const reauthTwoMember = cases.find((c) => c.name === "2 of 3 re-auth, member")!;
const oneBank = cases.find((c) => c.name === "one bank")!;

type Answer = { status: number; body: unknown } | Promise<{ status: number; body: unknown }>;

interface Server {
  connections: Connection[];
  me: typeof me | typeof meMember;
  /** Answers first (a status + body, or a promise of one to hold the request open). */
  override?: (method: string, path: string) => Answer | undefined;
  sent: string[];
}

function setup(server: Server) {
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      server.sent.push(`${req.method} ${path}`);
      const o = server.override?.(req.method, path);
      const answer = o
        ? await o
        : path === "/v1/connections"
          ? { status: 200, body: server.connections }
          : path === "/v1/me"
            ? { status: 200, body: server.me }
            : path === "/v1/family"
              ? { status: 200, body: server.me.role === "member" ? familyMember : familySolo }
              : { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      return new Response(JSON.stringify(answer.body), { status: answer.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <PlaidLinkProvider>
          <Banks />
        </PlaidLinkProvider>
      </ToastProvider>
    </QueryClientProvider>,
  );
  return qc;
}

const server = (connections: unknown[], who: "owner" | "member" = "owner"): Server => ({
  connections: structuredClone(connections) as Connection[],
  me: who === "owner" ? me : meMember,
  sent: [],
});

const header = (name: string | RegExp = /banks connected/) => screen.findByRole("button", { name });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(golden.now));
});
afterEach(() => {
  vi.useRealTimers();
  localStorage.clear();
});

describe("Accounts › banks summary", () => {
  it("collapsed by default: the shared summary, the re-auth bank pinned with its Fix, no Sync now", async () => {
    setup(server(reauthOne.connections));
    const toggle = await header(reauthOne.summary!.accessibilityLabel);
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    expect(toggle).toHaveAttribute("aria-controls", "banks-list-accounts");
    expect(document.getElementById("banks-list-accounts")).not.toBeVisible();
    expect(toggle).toHaveTextContent(reauthOne.summary!.title);
    expect(toggle).toHaveTextContent(`${reauthOne.summary!.status} · ${reauthOne.summary!.detail}`);
    const pinned = screen.getByRole("list", { name: reauthOne.summary!.status });
    expect(within(pinned).getByText("Needs re-auth · syncing paused")).toBeVisible();
    expect(within(pinned).getByRole("button", { name: reauthOne.summary!.pinned[0]!.fixLabel })).toHaveTextContent("Fix");
    expect(screen.queryByRole("button", { name: /^Sync now/ })).toBeNull();
  });

  it("logos: the pinned re-auth row shows its bank's logo; opened, the re-auth body keeps the warning tile, the others their logo or today's tile", async () => {
    setup(server(reauthOne.connections));
    await header();
    const pinned = screen.getByRole("list", { name: reauthOne.summary!.status });
    const sample = reauthOne.connections.find((c) => c.id === "item-sample")!;
    expect([...pinned.querySelectorAll("img")].map((i) => i.getAttribute("src"))).toEqual([`${DEFAULT_API_BASE}${sample.logoUrl}`]);
    await userEvent.setup().click(await header());
    const bodies = [...document.querySelectorAll("#banks-list-accounts article")];
    const imgs = bodies.map((b) => b.querySelector("img")?.getAttribute("src") ?? null);
    const bcu = reauthOne.connections.find((c) => c.id === "item-bcu")!;
    // Checking (re-auth): the warning tile; BCU: its logo; the 529 plan: no logo.
    expect(imgs).toEqual([null, `${DEFAULT_API_BASE}${bcu.logoUrl}`, null]);
    expect(bodies[0]!.querySelector("[data-bank-logo]")).toBeNull();
    expect(bodies[2]!.querySelector("[data-bank-logo]")).toHaveAttribute("data-bank-logo", "none");
    for (const img of document.querySelectorAll("#banks-list-accounts img")) expect(img).toHaveAttribute("alt", "");
  });

  it("opens in place to every bank's card (re-auth first) and remembers it for Accounts only", async () => {
    setup(server(reauthOne.connections));
    const user = userEvent.setup();
    await user.click(await header());
    expect(await header()).toHaveAttribute("aria-expanded", "true");
    expect(await header()).toHaveFocus();
    const region = document.getElementById("banks-list-accounts")!;
    expect(region).toBeVisible();
    expect(within(region).getAllByRole("heading", { level: 3 }).map((h) => h.textContent)).toEqual([
      "Checking ••0000",
      "BCU Visa Signature ••4417",
      "Minnesota College Savings Plan",
    ]);
    expect(within(region).getAllByRole("button", { name: /^Sync now/ })).toHaveLength(2);
    expect(screen.queryByRole("list", { name: reauthOne.summary!.status })).toBeNull();
    expect(JSON.parse(localStorage.getItem(golden.banksSummary.expandedPrefKey)!)).toEqual(["accounts"]);
    expect(banksExpandedStore.isExpanded("overview")).toBe(false);
  });

  it("a bank's Sync now puts \"syncing…\" after the warning on the header", async () => {
    let answer!: (a: { status: number; body: unknown }) => void;
    const s = server(reauthOne.connections);
    s.override = (m, p) => (m === "POST" && p === "/v1/connections/item-bcu/sync" ? new Promise((r) => (answer = r)) : undefined);
    banksExpandedStore.setExpanded("accounts", true);
    setup(s);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Sync now: check BCU Visa Signature ••4417 for new transactions" }));
    const syncing = cases.find((c) => c.name === "re-auth and syncing")!.summary!;
    expect(await header(syncing.accessibilityLabel)).toHaveTextContent(`${syncing.status} · syncing…`);
    await act(async () => answer({ status: 200, body: { added: 2, modified: 0, removed: 0 } }));
    expect(await screen.findByText("2 new transactions.")).toBeInTheDocument();
  });

  it("Sync all banks: under the header (collapsed), syncs every Connected bank in turn, \"Syncing all banks…\" and \"syncing…\" while it runs", async () => {
    let answer!: (a: { status: number; body: unknown }) => void;
    const s = server(reauthOne.connections);
    s.override = (m, p) => {
      if (m !== "POST") return undefined;
      if (p === "/v1/connections/item-bcu/sync") return new Promise((r) => (answer = r));
      if (p === "/v1/connections/item-529/sync") return { status: 200, body: { added: 0, modified: 0, removed: 0, refreshing: true } };
      return undefined;
    };
    setup(s);
    const user = userEvent.setup();
    expect(await header()).toHaveAttribute("aria-expanded", "false");
    const button = screen.getByRole("button", { name: "Sync all banks" });
    expect(button).toBeVisible();
    await user.click(button);
    expect(button).toHaveTextContent("Syncing all banks…");
    const syncing = cases.find((c) => c.name === "re-auth and syncing")!.summary!;
    expect(await header(syncing.accessibilityLabel)).toHaveTextContent(`${syncing.status} · syncing…`);
    await act(async () => answer({ status: 200, body: { added: 0, modified: 0, removed: 0, refreshing: false } }));
    expect(await screen.findByText("Nothing new yet. Asked the bank to check again; sync again in a few minutes.")).toBeInTheDocument();
    expect(s.sent.filter((r) => r.startsWith("POST"))).toEqual(["POST /v1/connections/item-bcu/sync", "POST /v1/connections/item-529/sync"]);
    expect(screen.getByRole("button", { name: "Sync all banks" })).toHaveTextContent("Sync all banks");
  });

  it("Sync all banks: stays when opened, and each bank keeps its Sync now", async () => {
    banksExpandedStore.setExpanded("accounts", true);
    setup(server(reauthOne.connections));
    expect(await screen.findByRole("button", { name: "Sync all banks" })).toBeVisible();
    expect(screen.getAllByRole("button", { name: /^Sync now/ })).toHaveLength(2);
  });

  it("Sync all banks: none when every bank needs re-auth", async () => {
    setup(server(cases.find((c) => c.name === "all re-auth")!.connections));
    await header();
    expect(screen.queryByRole("button", { name: "Sync all banks" })).toBeNull();
  });

  it("1 → 2 → 1 banks: the single card, then the summary as stored, then the single card again with the flag kept", async () => {
    const s = server(oneBank.connections);
    const qc = setup(s);
    expect(await screen.findByRole("heading", { level: 3, name: "BCU Visa Signature ••4417" })).toBeVisible();
    expect(screen.queryByRole("button", { name: /banks connected/ })).toBeNull();

    s.connections = structuredClone(reauthOne.connections) as Connection[];
    await act(() => qc.invalidateQueries());
    const user = userEvent.setup();
    expect(await header()).toHaveAttribute("aria-expanded", "false");
    await user.click(await header());

    s.connections = structuredClone(oneBank.connections) as Connection[];
    await act(() => qc.invalidateQueries());
    await vi.waitFor(() => expect(screen.queryByRole("button", { name: /banks connected/ })).toBeNull());
    expect(screen.getByRole("button", { name: "Sync now: check BCU Visa Signature ••4417 for new transactions" })).toBeVisible();
    expect(banksExpandedStore.isExpanded("accounts")).toBe(true);

    s.connections = structuredClone(reauthOne.connections) as Connection[];
    await act(() => qc.invalidateQueries());
    expect(await header()).toHaveAttribute("aria-expanded", "true");
  });

  it("a member: no Fix, one plural note for 2 banks; becoming the owner brings Fix back, the flag untouched", async () => {
    const s = server(reauthTwoMember.connections, "member");
    const qc = setup(s);
    expect(await screen.findByText("Matt can reconnect them in Accounts.")).toBeVisible();
    const pinned = screen.getByRole("list", { name: reauthTwoMember.summary!.status });
    expect(within(pinned).getAllByRole("listitem")).toHaveLength(2);
    expect(screen.queryByRole("button", { name: /^Fix/ })).toBeNull();

    s.me = me;
    await act(() => qc.invalidateQueries());
    for (const b of reauthTwoMember.summary!.pinned) expect(await screen.findByRole("button", { name: b.fixLabel })).toBeVisible();
    expect(screen.queryByText("Matt can reconnect them in Accounts.")).toBeNull();
    expect(localStorage.getItem(golden.banksSummary.expandedPrefKey)).toBeNull();
  });

  it("a pinned Fix whose link token fails: \"Opening Plaid…\", then the error's message; Fix and the row stay", async () => {
    let answer!: (a: { status: number; body: unknown }) => void;
    const s = server(reauthOne.connections);
    s.override = (m, p) => (m === "POST" && p === "/v1/plaid/link-token" ? new Promise((r) => (answer = r)) : undefined);
    setup(s);
    const user = userEvent.setup();
    const bank = reauthOne.summary!.pinned[0]!;
    await user.click(await screen.findByRole("button", { name: bank.fixLabel }));
    expect(screen.getByRole("button", { name: bank.fixLabel })).toHaveTextContent("Opening Plaid…");
    const internal = errors.cases.find((c) => c.code === "internal")!;
    await act(async () => answer({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    expect(await screen.findByText(internal.expected.message)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: bank.fixLabel })).toHaveTextContent("Fix");
    expect(screen.getByRole("list", { name: reauthOne.summary!.status })).toBeVisible();
  });
});
