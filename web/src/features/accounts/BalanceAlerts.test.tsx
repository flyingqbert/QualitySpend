import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import connections from "../../../test/fixtures/connections.json";
import golden from "../../../test/golden/balance-alerts.json";
import me from "../../../test/fixtures/me.json";
import family from "../../../test/fixtures/family-solo.json";
import type { Api, ApiPaths } from "@/api/client";
import type { AccountUpdate, Connection } from "@/data/connections";
import { ToastProvider } from "@/ui";
import { Banks } from "./Banks";

/**
 * Balance alerts in account settings (design/balance-alerts/custom-amounts.md, phase C1 on the web: the switch; the
 * amount field comes in C4): a card's Near-limit switch under its credit limit, a checking account's Low balance switch
 * after the other switches, a card with no limit's helper line, the switch saving the default amount (or the clear),
 * and a failure rolling the switch back with "Couldn't save the alert. …".
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ link: vi.fn(), fix: vi.fn(), preparing: null }), isPreparing: () => false }));

const VISA = "BCU Visa Signature ••4417";
const CHECKING = "Checking ••0000";
const card500 = golden.cases.find((c) => c.name === "card at $500")!;
const cardOff = golden.cases.find((c) => c.name === "card off")!;
const checking500 = golden.cases.find((c) => c.name === "checking below $500")!;

type Patch = { path: string; body: AccountUpdate };

function setup({ fail = false, change }: { fail?: boolean; change?: (list: Connection[]) => void } = {}) {
  const list = structuredClone(connections) as unknown as Connection[];
  change?.(list);
  const patches: Patch[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
      if (req.method === "PATCH") {
        const body = (await req.json()) as AccountUpdate;
        patches.push({ path, body });
        if (fail) return json(500, { code: "internal", message: "boom", field: null });
        const a = list.flatMap((c) => c.accounts).find((x) => `/v1/accounts/${x.id}` === path)!;
        if (body.creditAlertLeftCents != null) a.creditAlertLeftCents = body.creditAlertLeftCents;
        if (body.clearCreditAlert) a.creditAlertLeftCents = null;
        if (body.lowBalanceCents != null) a.lowBalanceCents = body.lowBalanceCents;
        if (body.clearLowBalance) a.lowBalanceCents = null;
        return json(200, a);
      }
      const body = path === "/v1/connections" ? list : path === "/v1/me" ? me : path === "/v1/family" ? family : null;
      return json(body ? 200 : 404, body ?? { code: "not_found", message: "Not found", field: null });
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
  return { patches };
}

async function openSettings(user: ReturnType<typeof userEvent.setup>, title: string) {
  await user.click(await screen.findByRole("button", { name: new RegExp(`^${title}`) }));
  return screen.findByRole("dialog", { name: title });
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(2026, 10, 28, 15));
  localStorage.setItem("hide_balances", "false");
});
afterEach(() => {
  vi.useRealTimers();
  localStorage.clear();
});

describe("a card", () => {
  it("shows the Near-limit switch under the credit limit, on at $500", async () => {
    setup();
    const panel = await openSettings(userEvent.setup(), VISA);
    const sw = within(panel).getByRole("switch", { name: new RegExp(`^${card500.item!.title}`) });
    expect(sw).toBeChecked();
    expect(within(panel).getByText(card500.item!.description!)).toBeInTheDocument();
    for (const h of card500.item!.help!) expect(within(panel).getByText(h)).toBeInTheDocument();
    const limit = within(panel).getByRole("textbox", { name: "Credit limit" });
    expect(limit.compareDocumentPosition(sw) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("off sends the clear, and on again sends 10% of the limit", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const sw = within(panel).getByRole("switch", { name: /^Near-limit alert/ });
    await user.click(sw);
    expect(await within(panel).findByText(cardOff.item!.description!)).toBeInTheDocument();
    await waitFor(() => expect(patches).toEqual([{ path: "/v1/accounts/acc-bcu-4417", body: { clearCreditAlert: true } }]));
    await user.click(within(panel).getByRole("switch", { name: /^Near-limit alert/ }));
    expect(await within(panel).findByText(card500.item!.description!)).toBeInTheDocument();
    await waitFor(() => expect(patches.at(-1)?.body).toEqual({ creditAlertLeftCents: 50_000 }));
  });

  it("a failed save rolls the switch back and says why", async () => {
    const { patches } = setup({ fail: true });
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    await user.click(within(panel).getByRole("switch", { name: /^Near-limit alert/ }));
    expect(await screen.findByText(/^Couldn't save the alert\. .+/)).toBeInTheDocument();
    await waitFor(() => expect(within(panel).getByRole("switch", { name: /^Near-limit alert/ })).toBeChecked());
    expect(patches.map((p) => p.body)).toEqual([{ clearCreditAlert: true }]);
  });

  it("without a limit: one helper line and no switch", async () => {
    setup({ change: (l) => void (l[0]!.accounts[0]!.creditLimitCents = null) });
    const panel = await openSettings(userEvent.setup(), VISA);
    expect(within(panel).getByText("Add a credit limit to get a near-limit alert.")).toBeInTheDocument();
    expect(within(panel).queryByRole("switch", { name: /^Near-limit alert/ })).toBeNull();
  });
});

describe("checking", () => {
  it("shows the Low balance switch after the switches; on sends $500", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, CHECKING);
    const sw = within(panel).getByRole("switch", { name: /^Low balance alert/ });
    expect(sw).not.toBeChecked();
    const count = within(panel).getByRole("switch", { name: "Count in Overview & budgets" });
    expect(count.compareDocumentPosition(sw) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    await user.click(sw);
    expect(await within(panel).findByText(checking500.item!.description!)).toBeInTheDocument();
    await waitFor(() => expect(patches).toEqual([{ path: "/v1/accounts/acc-sample-0000", body: { lowBalanceCents: 50_000 } }]));
  });
});
