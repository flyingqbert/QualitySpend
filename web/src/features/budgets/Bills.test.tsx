import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import bills from "../../../test/fixtures/bills-2026-11.json";
import labels from "../../../test/fixtures/labels.json";
import golden from "../../../test/golden/bills.json";
import type { Api, ApiPaths } from "@/api/client";
import { billKeys, type BillMonth } from "@/data/bills";
import { ToastProvider } from "@/ui";
import { Bills } from "./Bills";

/**
 * Budgets › Bills (PLAN §10 P3) against the typed client over a scripted fetch: November's cards, totals and math are
 * the golden ones as the server sent them, a card's chart shows the server's average / high / low and each month's
 * caption (arrow keys move between months), and setting a label shows at once and goes back if the server says no.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

const NOV = golden.months[0]!;
const chart = (typeId: string) => golden.charts.find((c) => c.typeId === typeId)!;

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;

function setup(script: Script = () => undefined, today = "2026-11-28T12:00:00") {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(today));
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  const requests: { method: string; path: string; query: URLSearchParams; body: unknown }[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const url = new URL(req.url);
      const path = url.pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      requests.push({ method: req.method, path, query: url.searchParams, body });
      const history = /^\/v1\/bill-types\/([^/]+)\/chart$/.exec(path);
      const reply: Reply = (await script(req.method, path, body)) ??
        (req.method === "GET" && path === "/v1/bills/2026-11"
          ? { status: 200, body: bills }
          : history && req.method === "GET"
            ? { status: 200, body: chart(history[1]!).chart }
            : req.method === "GET" && path === "/v1/labels"
              ? { status: 200, body: labels }
              : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={qc}>
      <ToastProvider>{children}</ToastProvider>
    </QueryClientProvider>
  );
  render(<Bills month="2026-11" />, { wrapper });
  return { qc, requests };
}

afterEach(() => vi.useRealTimers());

const card = (qc: QueryClient, typeId: string) => qc.getQueryData<BillMonth>(billKeys.month("2026-11"))!.cards.find((c) => c.typeId === typeId)!;
const accessible = (typeId: string) => NOV.cards.find((c) => c.typeId === typeId)!.accessibilityText;

describe("Bills", () => {
  it("November's cards, totals and math are the golden ones, as the server sent them", async () => {
    setup();
    const billsSection = await screen.findByRole("region", { name: `Bills ${NOV.billsTotalText}` });
    expect(within(within(billsSection).getByRole("list")).getAllByRole("button").map((b) => b.getAttribute("aria-label"))).toEqual(
      NOV.billIds.map((id) => NOV.cards.find((c) => c.typeId === id)!.accessibilityText),
    );
    const withholding = screen.getByRole("region", { name: `Withholding ${NOV.withholdingTotalText}` });
    expect(within(within(withholding).getByRole("list")).getAllByRole("button")).toHaveLength(NOV.withholdingIds.length);
    const math = screen.getByRole("region", { name: "This month's math" });
    expect(within(math).getAllByRole("definition").map((d) => d.textContent)).toEqual([NOV.balanceBeforeText, NOV.billsTotalText, NOV.withholdingTotalText, NOV.leftText]);
    expect(screen.getByRole("textbox", { name: "Balance before" })).toHaveValue("4600");
    // This month has no lock.
    expect(screen.queryByRole("button", { name: /^(Unlock|Lock) / })).toBeNull();
  });

  it("Left below $0 carries a warning icon; a card with no amount shows a dash", async () => {
    const shapes = golden.months.find((m) => m.name === "shapes")!;
    setup((method, path) => (method === "GET" && path === "/v1/bills/2026-11" ? { status: 200, body: shapes.bills } : undefined));
    const math = await screen.findByRole("region", { name: "This month's math" });
    const left = within(math).getAllByRole("definition").at(-1)!;
    expect(left).toHaveTextContent(shapes.leftText!);
    expect(left.querySelector("svg")).not.toBeNull();
    expect(screen.getByRole("button", { name: shapes.cards.find((c) => c.typeId === "bill-gas")!.accessibilityText })).toHaveTextContent("—");
  });

  it("a month without a balance has no math", async () => {
    const noBalance = golden.months.find((m) => m.name === "noBalance")!;
    setup((method, path) => (method === "GET" && path === "/v1/bills/2026-11" ? { status: 200, body: noBalance.bills } : undefined));
    await screen.findByRole("region", { name: `Bills ${noBalance.billsTotalText}` });
    expect(screen.queryByRole("region", { name: "This month's math" })).toBeNull();
  });

  it("the empty month", async () => {
    setup((method, path) => (method === "GET" && path === "/v1/bills/2026-11" ? { status: 200, body: { ...bills, cards: [], balanceBeforeCents: null, leftCents: null } } : undefined));
    expect(await screen.findByRole("heading", { name: "No bills yet" })).toBeInTheDocument();
  });

  it("a failed load", async () => {
    setup((method, path) => (method === "GET" && path === "/v1/bills/2026-11" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined));
    expect(await screen.findByText("Couldn't load. Try again.")).toBeInTheDocument();
  });

  it("a card's chart: the server's average / high / low, each month's caption, arrow keys between months", async () => {
    const { requests } = setup();
    const user = userEvent.setup();
    const phone = chart("bill-phone");
    await user.click(await screen.findByRole("button", { name: NOV.cards.find((c) => c.typeId === "bill-phone")!.accessibilityText }));
    const dialog = await screen.findByRole("dialog", { name: "Phone" });
    expect(within(dialog).getByText("Now: AT&T")).toBeInTheDocument();
    const bars = await within(dialog).findByRole("group", { name: "Phone, last 12 months" });
    expect(within(bars).getAllByRole("button").map((b) => b.getAttribute("aria-label"))).toEqual(phone.captions.map((c) => c.replaceAll(" · ", ", ")));
    expect(requests.find((r) => r.path === "/v1/bill-types/bill-phone/chart")?.query.get("month")).toBe("2026-11");
    expect(within(dialog).getAllByRole("definition").map((d) => d.textContent)).toEqual([phone.average, phone.high, phone.low]);
    expect(within(dialog).getByText(phone.captions[11]!)).toBeInTheDocument();
    within(bars).getAllByRole("button")[11]!.focus();
    await user.keyboard("{ArrowLeft}");
    expect(within(bars).getAllByRole("button")[10]).toHaveFocus();
    expect(within(bars).getAllByRole("button")[10]).toHaveAttribute("aria-pressed", "true");
    expect(within(dialog).getByText(phone.captions[10]!)).toBeInTheDocument();
  });

  it("withholding has no label; a bill's label is set at once and goes back if the server says no", async () => {
    const reply = { resolve: (() => {}) as (r: Reply) => void };
    const { qc, requests } = setup((method) => (method === "PATCH" ? new Promise<Reply>((res) => (reply.resolve = res)) : undefined));
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: NOV.cards.find((c) => c.typeId === "bill-gas")!.accessibilityText }));
    const dialog = await screen.findByRole("dialog", { name: "Gas" });
    await user.click(within(dialog).getByRole("button", { name: "Label Bill: Gas" }));
    const picker = await screen.findByRole("dialog", { name: "Label for Gas" });
    await user.click(within(picker).getByRole("radio", { name: "Kids" }));
    await waitFor(() => expect(qc.getQueryData<BillMonth>(billKeys.month("2026-11"))!.cards.find((c) => c.typeId === "bill-gas")!.labelName).toBe("Kids"));
    expect(requests.find((r) => r.method === "PATCH")).toMatchObject({ path: "/v1/bill-types/bill-gas", body: { labelId: "label-kids", month: "2026-11" } });
    expect(within(screen.getByRole("dialog", { name: "Gas" })).getByRole("button", { name: "Label Kids" })).toBeInTheDocument();
    await act(async () => reply.resolve({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(qc.getQueryData<BillMonth>(billKeys.month("2026-11"))!.cards.find((c) => c.typeId === "bill-gas")!.labelName).toBe("Bill: Gas");

    await user.keyboard("{Escape}");
    await user.click(screen.getByRole("button", { name: NOV.cards.find((c) => c.typeId === "bill-min")!.accessibilityText }));
    const min = await screen.findByRole("dialog", { name: "Account Min Balance" });
    expect(within(min).queryByRole("button", { name: /^Label/ })).toBeNull();
  });

  it("a bill's amount before it posts: checked, shown at once, back if the server says no, closed once saved", async () => {
    const replies: ((r: Reply) => void)[] = [];
    // The server's month: what a refetch after a save gets.
    let current: unknown = bills;
    const { qc, requests } = setup((method, path) =>
      method === "PUT" || method === "DELETE"
        ? new Promise<Reply>((res) => replies.push(res))
        : method === "GET" && path === "/v1/bills/2026-11"
          ? { status: 200, body: current }
          : undefined,
    );
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: accessible("bill-gas") }));
    const dialog = await screen.findByRole("dialog", { name: "Gas" });
    const field = within(dialog).getByRole("textbox", { name: "Amount for November 2026" });
    expect(field).toHaveValue("38.50");
    expect(within(dialog).getByText("Enter what you're paying. When the Bill: Gas transaction posts, the card switches to its amount.")).toBeInTheDocument();
    // Only an amount typed in this month can be removed.
    expect(within(dialog).queryByRole("button", { name: "Remove amount" })).toBeNull();

    await user.clear(field);
    await user.type(field, "abc{Enter}");
    expect(within(dialog).getByText("Enter an amount, like 835.19")).toBeInTheDocument();
    expect(requests.some((r) => r.method === "PUT")).toBe(false);

    await user.clear(field);
    await user.type(field, "41.20{Enter}");
    await waitFor(() => expect(card(qc, "bill-gas")).toMatchObject({ amountCents: 4120, source: "manual" }));
    expect(screen.getByRole("region", { name: "Bills $2,618.30", hidden: true })).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Saving…" })).toBeInTheDocument();
    expect(requests.find((r) => r.method === "PUT")).toMatchObject({ path: "/v1/bills/2026-11/types/bill-gas", body: { amountCents: 4120 } });
    await act(async () => replies.shift()!({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(card(qc, "bill-gas")).toMatchObject({ amountCents: 3850, source: "entry" });
    expect(screen.getByRole("dialog", { name: "Gas" })).toBeInTheDocument();
    expect(field).toHaveValue("41.20");

    await user.click(within(dialog).getByRole("button", { name: "Save" }));
    const saved = { ...bills, cards: bills.cards.map((c) => (c.typeId === "bill-gas" ? { ...c, amountCents: 4120, source: "manual" } : c)), billsTotalCents: 261830 };
    current = saved;
    await act(async () => replies.shift()!({ status: 200, body: saved }));
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "Gas" })).toBeNull());
    expect(card(qc, "bill-gas").source).toBe("manual");

    // Typed this month: it can be removed, and the card shows "—" again.
    await user.click(screen.getByRole("button", { name: /^Gas, Not posted yet, \$41\.20/ }));
    const again = await screen.findByRole("dialog", { name: "Gas" });
    await user.click(within(again).getByRole("button", { name: "Remove amount" }));
    await waitFor(() => expect(card(qc, "bill-gas").amountCents).toBeNull());
    expect(requests.find((r) => r.method === "DELETE")).toMatchObject({ path: "/v1/bills/2026-11/types/bill-gas" });
    current = { ...bills, cards: bills.cards.map((c) => (c.typeId === "bill-gas" ? { ...c, amountCents: null, source: null } : c)) };
    await act(async () => replies.shift()!({ status: 200, body: current }));
    await waitFor(() => expect(screen.queryByRole("dialog", { name: "Gas" })).toBeNull());
  });

  it("a posted bill's amount can't be typed over; withholding's can, and carries to next month", async () => {
    setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: accessible("bill-electric") }));
    const electric = await screen.findByRole("dialog", { name: "Electric" });
    expect(within(electric).queryByRole("textbox")).toBeNull();
    expect(within(electric).getByText(/transaction has posted, so this card shows its amount/)).toBeInTheDocument();
    await user.keyboard("{Escape}");
    await user.click(screen.getByRole("button", { name: accessible("bill-min") }));
    const min = await screen.findByRole("dialog", { name: "Account Min Balance" });
    expect(within(min).getByRole("textbox", { name: "Amount for November 2026" })).toHaveValue("200");
    expect(within(min).getByText("Next month starts from this amount until you change it.")).toBeInTheDocument();
  });

  it("a past month is locked until its lock is opened", async () => {
    setup(undefined, "2026-12-08T12:00:00");
    const user = userEvent.setup();
    const unlock = await screen.findByRole("button", { name: "Unlock November 2026" });
    await user.click(screen.getByRole("button", { name: accessible("bill-gas") }));
    expect(within(await screen.findByRole("dialog", { name: "Gas" })).queryByRole("textbox")).toBeNull();
    await user.keyboard("{Escape}");
    await user.click(unlock);
    expect(screen.getByRole("button", { name: "Lock November 2026" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: accessible("bill-gas") }));
    expect(within(await screen.findByRole("dialog", { name: "Gas" })).getByRole("textbox", { name: "Amount for November 2026" })).toBeInTheDocument();
  });

  it("Balance before: checked, saved on Enter or leaving the field, shown at once, back if the server says no", async () => {
    const replies: ((r: Reply) => void)[] = [];
    const { qc, requests } = setup((method) => (method === "PUT" ? new Promise<Reply>((res) => replies.push(res)) : undefined));
    const user = userEvent.setup();
    const field = await screen.findByRole("textbox", { name: "Balance before" });
    const month = () => qc.getQueryData<BillMonth>(billKeys.month("2026-11"))!;
    // Unchanged: nothing saves.
    await user.click(field);
    await user.keyboard("{Enter}");
    await user.tab();
    expect(requests.some((r) => r.method === "PUT")).toBe(false);

    await user.clear(field);
    await user.type(field, "0{Enter}");
    expect(screen.getByText("Enter an amount, like 835.19")).toBeInTheDocument();
    expect(requests.some((r) => r.method === "PUT")).toBe(false);

    await user.clear(field);
    await user.type(field, "5,005.75{Enter}");
    await waitFor(() => expect(month()).toMatchObject({ balanceBeforeCents: 500575, leftCents: 500575 - 261560 - 150000 }));
    expect(requests.find((r) => r.method === "PUT")).toMatchObject({ path: "/v1/bills/2026-11/balance", body: { balanceBeforeCents: 500575 } });
    await act(async () => replies.shift()!({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(month()).toMatchObject({ balanceBeforeCents: 460000, leftCents: 48440 });
    expect(field).toHaveValue("5,005.75");

    // Blank clears it, on leaving the field; the math goes with it.
    await user.clear(field);
    await user.tab();
    await waitFor(() => expect(month()).toMatchObject({ balanceBeforeCents: null, leftCents: null }));
    expect(requests.filter((r) => r.method === "PUT").at(-1)!.body).toEqual({ balanceBeforeCents: null });
    await act(async () => replies.shift()!({ status: 200, body: { ...bills, balanceBeforeCents: null, leftCents: null } }));
    expect(screen.queryByRole("region", { name: "This month's math" })).toBeNull();
    expect(field).toHaveValue("");
  });

  it("a locked past month has no Balance before", async () => {
    setup(undefined, "2026-12-08T12:00:00");
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Unlock November 2026" }));
    expect(screen.getByRole("textbox", { name: "Balance before" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Lock November 2026" }));
    expect(screen.queryByRole("textbox", { name: "Balance before" })).toBeNull();
  });
});
