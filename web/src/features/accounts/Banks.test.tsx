import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import connections from "../../../test/fixtures/connections.json";
import family from "../../../test/fixtures/family-solo.json";
import familyMember from "../../../test/fixtures/family-member.json";
import me from "../../../test/fixtures/me.json";
import meMember from "../../../test/fixtures/me-member.json";
import golden from "../../../test/golden/accounts.json";
import type { Api, ApiPaths } from "@/api/client";
import { ToastProvider } from "@/ui";
import { Banks } from "./Banks";

/**
 * Hide balances on Accounts: rows and the settings breakdown are masked with an Eye each; the Eye peeks one row (and
 * never opens the settings), a row click still opens them, and nothing read aloud has an amount or a bullet.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ link: vi.fn(), fix: vi.fn(), preparing: null }), isPreparing: () => false }));

function setup({ list = connections as unknown[], member = false } = {}) {
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const body = path === "/v1/connections" ? list : path === "/v1/me" ? (member ? meMember : me) : path === "/v1/family" ? (member ? familyMember : family) : null;
      return new Response(JSON.stringify(body ?? { code: "not_found", message: "Not found", field: null }), {
        status: body ? 200 : 404,
        headers: { "content-type": "application/json" },
      });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <Banks />
      </ToastProvider>
    </QueryClientProvider>,
  );
}

const visa = golden.accounts.find((a) => a.account.id === "acc-bcu-4417")!;
const checking = golden.accounts.find((a) => a.account.id === "acc-sample-0000")!;

const names = () =>
  [...document.querySelectorAll("[aria-label], .visually-hidden")].map((el) => el.getAttribute("aria-label") ?? el.textContent ?? "").filter(Boolean);

beforeEach(() => localStorage.setItem("hide_balances", "true"));
afterEach(() => localStorage.clear());

describe("Accounts with Hide balances on", () => {
  it("masks every row; nothing said has an amount or a bullet beyond the account mask", async () => {
    setup();
    expect(await screen.findByRole("button", { name: visa.hidden.accessibilityLabel })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: checking.hidden.accessibilityLabel })).toBeInTheDocument();
    expect(screen.queryByText(visa.balanceText!)).toBeNull();
    for (const n of names()) {
      const withoutTitles = n.replace(visa.title, "").replace(checking.title, "");
      expect(withoutTitles).not.toMatch(/\$\d/);
      expect(withoutTitles).not.toContain("•");
    }
  });

  it("the Eye peeks one row without opening its settings; another Eye moves the peek; the row still opens", async () => {
    setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: `Show balance for ${visa.title}` }));
    expect(screen.getByRole("button", { name: visa.accessibilityLabel })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: `Hide balance for ${visa.title}` })).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).toBeNull();
    await user.click(screen.getByRole("button", { name: `Show balance for ${checking.title}` }));
    expect(screen.getByRole("button", { name: visa.hidden.accessibilityLabel })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: checking.accessibilityLabel })).toBeInTheDocument();
    // A row click opens its settings: the breakdown there is its own (masked) group with its own Eye.
    await user.click(screen.getByRole("button", { name: visa.hidden.accessibilityLabel }));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
  });

  it("the settings breakdown is masked with an Eye; peeking it shows the real lines", async () => {
    setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: checking.hidden.accessibilityLabel }));
    const sheet = await screen.findByRole("dialog");
    expect(within(sheet).getByText(checking.hidden.breakdown!.accessibilityText)).toBeInTheDocument();
    await user.click(within(sheet).getByRole("button", { name: "Show amounts" }));
    expect(within(sheet).getAllByText(checking.breakdown!.accessibilityText)).not.toHaveLength(0);
    expect(within(sheet).getByText(checking.breakdown!.freeText)).toBeInTheDocument();
  });

  it("turning it off shows the real rows and drops the Eyes", async () => {
    setup();
    await screen.findByRole("button", { name: visa.hidden.accessibilityLabel });
    act(() => {
      localStorage.setItem("hide_balances", "false");
      window.dispatchEvent(new StorageEvent("storage", { key: "hide_balances" }));
    });
    expect(screen.getByRole("button", { name: visa.accessibilityLabel })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: `Show balance for ${visa.title}` })).toBeNull();
  });
});

describe("account groups", () => {
  beforeEach(() => localStorage.setItem("hide_balances", "false"));

  it("groups cards and loans before checking and savings, each open, with its count", async () => {
    setup();
    const cards = await screen.findByRole("button", { name: /Cards and loans/ });
    const bank = screen.getByRole("button", { name: /Checking and savings/ });
    expect(cards).toHaveAttribute("aria-expanded", "true");
    expect(cards).toHaveTextContent("1 account");
    expect(cards.compareDocumentPosition(bank) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(within(screen.getByRole("list", { name: "Cards and loans" })).getByRole("button", { name: visa.accessibilityLabel })).toBeVisible();
    // Each group header is an h3 under the section's h2 (accordion: heading > button).
    expect(screen.getByRole("heading", { level: 3, name: /Cards and loans/ })).toContainElement(cards);
  });

  it("a tap closes a group in place and this browser remembers it", async () => {
    setup();
    const cards = await screen.findByRole("button", { name: /Cards and loans/ });
    await userEvent.click(cards);
    expect(cards).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByRole("button", { name: visa.accessibilityLabel })).toBeNull();
    expect(screen.getByRole("button", { name: checking.accessibilityLabel })).toBeVisible();
    expect(JSON.parse(localStorage.getItem("accounts_collapsed_groups")!)).toEqual(["cards_loans"]);
    await userEvent.click(cards);
    expect(cards).toHaveAttribute("aria-expanded", "true");
    expect(JSON.parse(localStorage.getItem("accounts_collapsed_groups")!)).toEqual([]);
  });

  it("starts closed when this browser stored it closed", async () => {
    localStorage.setItem("accounts_collapsed_groups", JSON.stringify(["checking_savings"]));
    setup();
    expect(await screen.findByRole("button", { name: /Checking and savings/ })).toHaveAttribute("aria-expanded", "false");
  });

  const region = () => screen.findByRole("region", { name: "Accounts in QualitySpend" });

  it("the active line is in the section, right after its title, before the groups; Manage comes last", async () => {
    setup();
    const section = await region();
    const title = within(section).getByRole("heading", { level: 2, name: "Accounts in QualitySpend" });
    const active = within(section).getByText("2 of 2 accounts active");
    expect(title.nextElementSibling).toBe(active);
    const cards = within(section).getByRole("button", { name: /Cards and loans/ });
    const bank = within(section).getByRole("button", { name: checking.accessibilityLabel });
    const manage = await within(section).findByRole("button", { name: /^Manage Plaid accounts/ });
    expect(active.compareDocumentPosition(cards) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(bank.compareDocumentPosition(manage) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("a member's section has the groups but no Manage", async () => {
    setup({ member: true });
    expect(await screen.findByText("Matt manages the family's banks and account settings.")).toBeVisible();
    const section = await region();
    expect(within(section).getAllByRole("heading", { level: 3 })).toHaveLength(2);
    expect(within(section).queryByRole("button", { name: /^Manage Plaid accounts/ })).toBeNull();
  });

  it("one kind of account: one list, no group headings", async () => {
    setup({ list: connections.filter((c) => c.id === "item-bcu") });
    const section = await region();
    expect(within(section).getByText("1 of 1 account active")).toBeVisible();
    expect(within(section).getAllByRole("list")).toHaveLength(1);
    expect(within(section).queryByRole("heading", { level: 3 })).toBeNull();
    expect(within(section).getByRole("button", { name: visa.accessibilityLabel })).toBeVisible();
  });
});
