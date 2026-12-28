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
 * Balance alerts and the credit limit in account settings (design/balance-alerts/custom-amounts.md §3, phase C4): a
 * card's Near-limit switch under its credit limit, a checking account's Low balance switch after the other switches, a
 * card with no limit's helper line, the switch saving the pre-fill (or the clear), the amount field and the credit
 * limit saving on Enter / blur / the panel closing (no Save button) through the per-account queue, field errors, a
 * failure while open (the field) and after close (a toast), and bad text on close (a toast).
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

/** Holds every PATCH until [release] (rapid saves). */
function gate() {
  let open: () => void = () => undefined;
  const wait = new Promise<void>((r) => (open = r));
  return { wait, release: () => open() };
}

function setup({
  fail = false,
  failWhen,
  hold,
  change,
}: { fail?: boolean; failWhen?: (body: AccountUpdate) => boolean; hold?: Promise<void>; change?: (list: Connection[]) => void } = {}) {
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
        if (hold) await hold;
        if (fail || failWhen?.(body)) return json(500, { code: "internal", message: "boom", field: null });
        const a = list.flatMap((c) => c.accounts).find((x) => `/v1/accounts/${x.id}` === path)!;
        if (body.creditAlertLeftCents != null) a.creditAlertLeftCents = body.creditAlertLeftCents;
        if (body.clearCreditAlert) a.creditAlertLeftCents = null;
        if (body.lowBalanceCents != null) a.lowBalanceCents = body.lowBalanceCents;
        if (body.clearLowBalance) a.lowBalanceCents = null;
        if (body.creditLimitCents != null) a.manualCreditLimitCents = body.creditLimitCents;
        if (body.clearCreditLimit) a.manualCreditLimitCents = null;
        return json(200, structuredClone(a));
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

const INTERNAL = "Something went wrong. Try again.";
const patchBodies = (patches: Patch[]) => patches.map((p) => p.body);

describe("the amount field", () => {
  it("shows the saved amount under the switch; Enter saves cents once (blur after it sends nothing)", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    expect(within(panel).queryByRole("button", { name: "Save limit" })).toBeNull();
    const field = within(panel).getByRole("textbox", { name: card500.item!.fieldLabel! });
    expect(field).toHaveValue("500");
    await user.clear(field);
    await user.type(field, "412.50{Enter}");
    await waitFor(() => expect(patchBodies(patches)).toEqual([{ creditAlertLeftCents: 41_250 }]));
    expect(await within(panel).findByText("When $412.50 or less of credit is left.")).toBeInTheDocument();
    await user.tab();
    await new Promise((r) => setTimeout(r, 20));
    expect(patchBodies(patches)).toEqual([{ creditAlertLeftCents: 41_250 }]);
  });

  it("blur saves too; bad text shows its error (ink, not warning) and sends nothing", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const field = within(panel).getByRole("textbox", { name: "Credit left at or below" });
    await user.clear(field);
    await user.type(field, "6000{Enter}");
    expect(await within(panel).findByText("Enter an amount less than the $5,000.00 limit.")).toBeInTheDocument();
    expect(field).toHaveAttribute("aria-invalid", "true");
    await user.clear(field);
    await user.tab();
    expect(await within(panel).findByText("Enter an amount, or turn the alert off.")).toBeInTheDocument();
    // Typing clears the error; blur saves.
    await user.type(field, "700");
    expect(within(panel).queryByText("Enter an amount, or turn the alert off.")).toBeNull();
    await user.tab();
    await waitFor(() => expect(patchBodies(patches)).toEqual([{ creditAlertLeftCents: 70_000 }]));
  });

  it("off, then on again, brings back the amount it held", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const field = within(panel).getByRole("textbox", { name: "Credit left at or below" });
    await user.clear(field);
    await user.type(field, "600{Enter}");
    await waitFor(() => expect(patches).toHaveLength(1));
    const sw = within(panel).getByRole("switch", { name: /^Near-limit alert/ });
    await user.click(sw);
    expect(within(panel).queryByRole("textbox", { name: "Credit left at or below" })).toBeNull();
    await user.click(sw);
    expect(await within(panel).findByRole("textbox", { name: "Credit left at or below" })).toHaveValue("600");
    await waitFor(() => expect(patchBodies(patches)).toEqual([{ creditAlertLeftCents: 60_000 }, { clearCreditAlert: true }, { creditAlertLeftCents: 60_000 }]));
    // Announced once, politely (focus stays on the switch).
    expect(within(panel).getByText("Credit left at or below, $600")).toHaveAttribute("aria-live", "polite");
  });

  it("a failed save keeps the typed text with the error; the description keeps the saved amount", async () => {
    setup({ fail: true, change: (l) => void (l.flatMap((c) => c.accounts).find((a) => a.id === "acc-sample-0000")!.lowBalanceCents = 50_000) });
    const user = userEvent.setup();
    const panel = await openSettings(user, CHECKING);
    const field = within(panel).getByRole("textbox", { name: "Balance below" });
    await user.clear(field);
    await user.type(field, "300{Enter}");
    expect(await within(panel).findByText(INTERNAL)).toBeInTheDocument();
    expect(field).toHaveValue("300");
    expect(within(panel).getByText("When a sync brings it below $500.")).toBeInTheDocument();
    expect(screen.queryByText(/^Couldn't save the alert/)).toBeNull();
  });

  it("paused: the switch's description says why; the field has no error", async () => {
    setup({ change: (l) => void (l[0]!.accounts[0]!.creditLimitCents = 40_000) });
    const panel = await openSettings(userEvent.setup(), VISA);
    expect(within(panel).getByText("Paused: the amount isn't less than the $400.00 limit.")).toBeInTheDocument();
    expect(within(panel).getByRole("textbox", { name: "Credit left at or below" })).not.toHaveAttribute("aria-invalid");
  });

  it("rapid off, on, off while a save is in flight ends off and never sends an amount after the clear", async () => {
    const g = gate();
    const { patches } = setup({ hold: g.wait });
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const field = within(panel).getByRole("textbox", { name: "Credit left at or below" });
    await user.clear(field);
    await user.type(field, "700{Enter}");
    const sw = within(panel).getByRole("switch", { name: /^Near-limit alert/ });
    await user.click(sw);
    await user.click(sw);
    await user.click(sw);
    expect(sw).not.toBeChecked();
    g.release();
    await waitFor(() => expect(patchBodies(patches)).toEqual([{ creditAlertLeftCents: 70_000 }, { clearCreditAlert: true }]));
    expect(sw).not.toBeChecked();
  });
});

describe("closing the panel", () => {
  it("saves typed text: the limit first, then the amount, checked against the new limit", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const limit = within(panel).getByRole("textbox", { name: "Credit limit" });
    await user.type(limit, "8000");
    const field = within(panel).getByRole("textbox", { name: "Credit left at or below" });
    await user.clear(field);
    await user.type(field, "6000");
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() => expect(patchBodies(patches)).toEqual([{ creditLimitCents: 800_000 }, { creditAlertLeftCents: 600_000 }]));
  });

  it("drops bad text and says so", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const field = within(panel).getByRole("textbox", { name: "Credit left at or below" });
    await user.clear(field);
    await user.type(field, "abc");
    await user.keyboard("{Escape}");
    expect(await screen.findByText("Alert amount not saved. Enter an amount like 500 or 500.50.")).toBeInTheDocument();
    expect(patches).toEqual([]);
  });

  it("a save that fails after the panel closed says so on Accounts", async () => {
    const g = gate();
    setup({ hold: g.wait, failWhen: (b) => b.creditAlertLeftCents != null });
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const field = within(panel).getByRole("textbox", { name: "Credit left at or below" });
    await user.clear(field);
    await user.type(field, "700{Enter}");
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    g.release();
    expect(await screen.findByText(`Couldn't save the alert. ${INTERNAL}`)).toBeInTheDocument();
  });
});

describe("the credit limit", () => {
  it("Enter saves cents; a bad amount says how; clearing it and leaving is Remove limit", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    const limit = within(panel).getByRole("textbox", { name: "Credit limit" });
    await user.type(limit, "0{Enter}");
    expect(await within(panel).findByText("Enter a limit like 5,000")).toBeInTheDocument();
    await user.clear(limit);
    await user.type(limit, "4,500{Enter}");
    await waitFor(() => expect(patchBodies(patches)).toEqual([{ creditLimitCents: 450_000 }]));
    await waitFor(() => expect(limit).toHaveValue("4500.00"));
    expect(within(panel).getByRole("button", { name: "Remove limit" })).toBeInTheDocument();
    await user.clear(limit);
    await user.tab();
    await waitFor(() => expect(patchBodies(patches).at(-1)).toEqual({ clearCreditLimit: true }));
    expect(within(panel).queryByRole("button", { name: "Remove limit" })).toBeNull();
  });

  it("Remove limit sends the clear; a failure puts the limit back and says why under the field", async () => {
    const { patches } = setup({ failWhen: (b) => b.clearCreditLimit === true, change: (l) => void (l[0]!.accounts[0]!.manualCreditLimitCents = 450_000) });
    const user = userEvent.setup();
    const panel = await openSettings(user, VISA);
    await user.click(within(panel).getByRole("button", { name: "Remove limit" }));
    expect(await within(panel).findByText(INTERNAL)).toBeInTheDocument();
    expect(patchBodies(patches)).toEqual([{ clearCreditLimit: true }]);
    expect(within(panel).getByRole("button", { name: "Remove limit" })).toBeInTheDocument();
  });
});
