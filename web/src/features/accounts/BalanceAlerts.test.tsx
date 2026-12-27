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
 * Balance alerts in account settings (design/balance-alerts P4, web): a card's Near-limit row under its credit limit, a
 * checking account's Low balance row, a card with no limit's helper line, the level list swapped in (focus on the saved
 * level, help lines, back with Esc), a click saving one field (or its clear) and going back with focus on the row, the
 * same level sending nothing, and a failure rolling the value back with "Couldn't save the alert. …".
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ link: vi.fn(), fix: vi.fn(), preparing: null }), isPreparing: () => false }));

const VISA = "BCU Visa Signature ••4417";
const CHECKING = "Checking ••0000";
const card90 = golden.cases.find((c) => c.name === "card at 90%")!;
const checkingOff = golden.cases.find((c) => c.name === "checking off")!;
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
        if (body.creditAlertPercent != null) a.creditAlertPercent = body.creditAlertPercent;
        if (body.clearCreditAlert) a.creditAlertPercent = null;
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
  it("shows the Near-limit row under the credit limit, as one named button", async () => {
    setup();
    const panel = await openSettings(userEvent.setup(), VISA);
    const row = within(panel).getByRole("button", { name: card90.item!.accessibilityLabel! });
    expect(row).toHaveTextContent("90%");
    const limit = within(panel).getByRole("textbox", { name: "Credit limit" });
    expect(limit.compareDocumentPosition(row) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("opens the level list in place: focus on the saved level, help lines, Esc goes back without saving", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    await user.click(within(panel).getByRole("button", { name: card90.item!.accessibilityLabel! }));
    const list = await screen.findByRole("dialog", { name: "Near-limit alert" });
    const group = within(list).getByRole("radiogroup", { name: "Near-limit alert" });
    expect(within(group).getAllByRole("radio").map((r) => r.textContent)).toEqual(card90.list!.options.map((o) => o.label));
    const saved = within(group).getByRole("radio", { name: "90% of the limit" });
    expect(saved).toHaveAttribute("aria-checked", "true");
    await waitFor(() => expect(saved).toHaveFocus());
    for (const h of card90.list!.help) expect(within(list).getByText(h)).toBeInTheDocument();
    expect(within(list).getByRole("button", { name: card90.list!.backLabel })).toBeInTheDocument();
    expect(within(list).queryByRole("button", { name: "Done" })).toBeNull();
    await user.keyboard("{Escape}");
    const back = await screen.findByRole("dialog", { name: VISA });
    await waitFor(() => expect(within(back).getByRole("button", { name: card90.item!.accessibilityLabel! })).toHaveFocus());
    expect(patches).toHaveLength(0);
  });

  it("a click saves one field and goes back with the new value; Off sends its clear; the saved level sends nothing", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    await user.click(within(panel).getByRole("button", { name: /^Near-limit alert, 90%/ }));
    await user.click(await screen.findByRole("radio", { name: "75% of the limit" }));
    const row = await screen.findByRole("button", { name: "Near-limit alert, 75%, When this card passes 75% of its limit." });
    await waitFor(() => expect(row).toHaveFocus());
    await waitFor(() => expect(patches).toEqual([{ path: "/v1/accounts/acc-bcu-4417", body: { creditAlertPercent: 75 } }]));

    await user.click(row);
    await user.click(await screen.findByRole("radio", { name: "75% of the limit" }));
    await screen.findByRole("button", { name: /^Near-limit alert, 75%/ });
    expect(patches).toHaveLength(1);

    await user.click(screen.getByRole("button", { name: /^Near-limit alert, 75%/ }));
    await user.click(await screen.findByRole("radio", { name: "Off" }));
    expect(await screen.findByRole("button", { name: "Near-limit alert, Off, Get an alert before this card reaches its limit." })).toBeInTheDocument();
    await waitFor(() => expect(patches.at(-1)?.body).toEqual({ clearCreditAlert: true }));
  });

  it("a failed save rolls the value back and says why", async () => {
    const { patches } = setup({ fail: true });
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    await user.click(within(panel).getByRole("button", { name: /^Near-limit alert, 90%/ }));
    await user.click(await screen.findByRole("radio", { name: "50% of the limit" }));
    expect(await screen.findByText(/^Couldn't save the alert\. .+/)).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: card90.item!.accessibilityLabel! })).toBeInTheDocument();
    expect(patches.map((p) => p.body)).toEqual([{ creditAlertPercent: 50 }]);
  });

  it("without a limit: one helper line and no row", async () => {
    setup({ change: (l) => void (l[0]!.accounts[0]!.creditLimitCents = null) });
    const panel = await openSettings(userEvent.setup(), VISA);
    expect(within(panel).getByText("Add a credit limit to get a near-limit alert.")).toBeInTheDocument();
    expect(within(panel).queryByRole("button", { name: /^Near-limit alert/ })).toBeNull();
  });
});

describe("checking", () => {
  it("shows the Low balance row after the switches; a pick sends cents", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, CHECKING);
    const row = within(panel).getByRole("button", { name: checkingOff.item!.accessibilityLabel! });
    const count = within(panel).getByRole("switch", { name: "Count in Overview & budgets" });
    expect(count.compareDocumentPosition(row) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    await user.click(row);
    const list = await screen.findByRole("dialog", { name: "Low balance alert" });
    expect(within(list).getAllByRole("radio").map((r) => r.textContent)).toEqual(checkingOff.list!.options.map((o) => o.label));
    await user.click(within(list).getByRole("radio", { name: "Below $500" }));
    expect(await screen.findByRole("button", { name: checking500.item!.accessibilityLabel! })).toBeInTheDocument();
    await waitFor(() => expect(patches).toEqual([{ path: "/v1/accounts/acc-sample-0000", body: { lowBalanceCents: 50_000 } }]));
  });
});
