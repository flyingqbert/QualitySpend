import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import budget from "../../../test/fixtures/budget-2026-11.json";
import categories from "../../../test/fixtures/categories.json";
import overview from "../../../test/fixtures/overview-2026-11.json";
import fixture from "../../../test/fixtures/transactions.json";
import golden from "../../../test/golden/budgets.json";
import type { Api, ApiPaths } from "@/api/client";
import { budgetKeys, type BudgetMonth } from "@/data/budgets";
import { setupKeys, type Category } from "@/data/transactions";
import { ToastProvider } from "@/ui";
import { BudgetEditScreen } from "./BudgetEditScreen";
import { BudgetsScreen } from "./BudgetsScreen";

/**
 * Budgets › Spending and Edit budgets against the typed client over a scripted fetch: November's numbers are the
 * golden ones as sent, the month override replaces the month with the server's answer (and goes back on failure),
 * and Edit budgets' typed total, checks and optimistic save with rollback.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, params: new URLSearchParams(), push: vi.fn(), replace: vi.fn() }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("next/link", () => ({
  default: ({ href, children, ...rest }: { href: string; children: ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("next/navigation", () => ({
  useSearchParams: () => holder.params,
  usePathname: () => "/budgets/",
  useRouter: () => ({ push: holder.push, replace: holder.replace }),
}));

const NOV = golden.months[0]!;
type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;

function setup(ui: ReactNode, { script = () => undefined, wide = true, params = "" }: { script?: Script; wide?: boolean; params?: string } = {}) {
  holder.params = new URLSearchParams(params);
  holder.push.mockReset();
  holder.replace.mockReset();
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  vi.stubGlobal("matchMedia", (q: string) => ({ matches: q.includes("min-width: 1024px") ? wide : false, addEventListener() {}, removeEventListener() {} }));
  const requests: { method: string; path: string; query: string; body: unknown }[] = [];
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
      requests.push({ method: req.method, path, query: url.searchParams.toString(), body });
      const get = req.method === "GET";
      const reply: Reply = (await script(req.method, path, body)) ??
        (get && path === "/v1/budgets/2026-11"
          ? { status: 200, body: budget }
          : get && path === "/v1/categories"
            ? { status: 200, body: categories }
            : get && path === "/v1/overview"
              ? { status: 200, body: overview }
              : get && path === "/v1/transactions"
                ? { status: 200, body: { items: fixture.items.filter((t) => t.categoryId === url.searchParams.get("category")), nextCursor: null } }
                : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  const tree = (node: ReactNode) => (
    <QueryClientProvider client={qc}>
      <ToastProvider>{node}</ToastProvider>
    </QueryClientProvider>
  );
  const r = render(tree(ui));
  return { qc, requests, rerender: (node: ReactNode) => r.rerender(tree(node)) };
}

const deferred = () => {
  let resolve!: (r: Reply) => void;
  const promise = new Promise<Reply>((res) => (resolve = res));
  return { promise, resolve };
};

beforeEach(() => {
  localStorage.clear();
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-28T15:00:00"));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("Budgets › Spending, November 2026", () => {
  it("shows the server's figures, worded as the golden JSON says (desktop table)", async () => {
    setup(<BudgetsScreen />);
    const total = await screen.findByRole("region", { name: "Total budget" });
    expect(screen.getByText(NOV.daysLeftText!)).toBeInTheDocument();
    expect(within(screen.getByRole("region", { name: "Spending by category" })).getByText(NOV.spentText)).toBeInTheDocument();
    // The card comes first, above the spending bar.
    expect(total.compareDocumentPosition(screen.getByRole("region", { name: "Spending by category" })) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const bar = screen.getByRole("group", { name: "Spending by category" });
    expect(within(bar).getAllByRole("button").map((b) => b.getAttribute("aria-label"))).toEqual(NOV.segments.map((s) => `${s.text}. Find in list`));
    const table = screen.getByRole("table", { name: "Category budgets, November 2026" });
    const names = within(table).getAllByRole("rowheader").map((h) => h.textContent);
    expect(names.map((n) => n!.replace("Rolls over", ""))).toEqual(NOV.linesBySpent.map((id) => NOV.lines.find((l) => l.categoryId === id)!.name));
    const dining = NOV.lines.find((l) => l.categoryId === "cat-dining")!;
    expect(within(table).getByRole("meter", { name: "Dining out budget" })).toHaveAttribute("aria-valuetext", `${dining.statusText} · ${dining.percent}% of budget`);
    expect(within(table).getByText(dining.statusText)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Review $34.99 uncategorized" })).toHaveAttribute("href", "/review/");
    expect(await screen.findByText(golden.uncategorizedCaptions[1]!.text)).toBeInTheDocument();
  });

  it("phone: Android's rows, most spent first, each one link to that category's month", async () => {
    setup(<BudgetsScreen />, { wide: false });
    const list = await screen.findByRole("list", { name: "Category budgets" });
    const links = within(list).getAllByRole("link");
    expect(links.map((a) => a.getAttribute("aria-label"))).toEqual(NOV.linesBySpent.map((id) => NOV.lines.find((l) => l.categoryId === id)!.accessibilityText));
    expect(links[1]).toHaveAttribute("href", "/budgets/category/?month=2026-11&category=cat-dining");
  });

  it("a bar piece finds its rows (the rest fade); there's no table alternative (the rows are the table)", async () => {
    setup(<BudgetsScreen />);
    const user = userEvent.setup();
    const piece = await screen.findByRole("button", { name: `${NOV.segments[1]!.text}. Find in list` });
    await user.click(piece);
    expect(piece).toHaveAttribute("aria-pressed", "true");
    const table = screen.getByRole("table", { name: "Category budgets, November 2026" });
    const row = (name: string) => within(table).getByRole("button", { name: `${name}: budget and transactions` }).closest("tr")!;
    expect(row("Dining out").className).not.toMatch(/faded/);
    expect(row("Groceries").className).toMatch(/faded/);
    await user.click(piece);
    expect(row("Groceries").className).not.toMatch(/faded/);

    expect(screen.queryByRole("button", { name: "Show as table" })).toBeNull();
    expect(screen.queryByRole("table", { name: "Spending by category, November 2026" })).toBeNull();
  });

  it("a month with nothing budgeted says so and offers Edit budgets", async () => {
    setup(<BudgetsScreen />, { params: "month=2026-12", script: (m, p) => (m === "GET" && p === "/v1/budgets/2026-12" ? { status: 200, body: { ...budget, month: "2026-12", lines: [], uncategorizedCents: 0, totalSpentCents: 0, totalBudgetCents: 0, spentInBudgetedCents: 0, leftCents: 0, percent: 0, daysLeft: null } } : undefined) });
    expect(await screen.findByRole("heading", { name: "No budgets yet" })).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: "Spending by category" })).toBeNull();
  });

  it("a failed load shows the read message with Try again", async () => {
    setup(<BudgetsScreen />, { script: (m, p) => (m === "GET" && p === "/v1/budgets/2026-11" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined) });
    expect(await screen.findByRole("button", { name: "Try again" })).toBeInTheDocument();
  });
});

describe("Only categories with budgets", () => {
  const month = (name: string) => golden.months.find((m) => m.name === name)!;
  const serve = (name: string): Script => (method, path) => (method === "GET" && path === "/v1/budgets/2026-11" ? { status: 200, body: month(name).budget } : undefined);
  const pieces = () => within(screen.getByRole("group", { name: "Spending by category" })).getAllByRole("button").map((b) => b.getAttribute("aria-label"));

  it.each([true, false])("off by default; on shows the budgeted pieces, headline and caption, and is remembered (wide %s)", async (wide) => {
    const m = month("shapes");
    setup(<BudgetsScreen />, { script: serve("shapes"), wide });
    const user = userEvent.setup();
    const card = await screen.findByRole("region", { name: "Spending by category" });
    const toggle = within(card).getByRole("switch", { name: golden.spendingBarText.onlyBudgeted });
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(within(card).getByText(m.spentText)).toBeInTheDocument();
    expect(within(card).getByText("spent in November 2026")).toBeInTheDocument();
    expect(pieces()).toEqual(m.segments.map((s) => `${s.text}. Find in list`));

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(within(card).getByText(m.budgetedSpentText)).toBeInTheDocument();
    expect(within(card).getByText(golden.spendingBarText.spentInBudgeted)).toBeInTheDocument();
    expect(pieces()).toEqual(m.budgetedSegments.map((s) => `${s.text}. Find in list`));
    expect(localStorage.getItem("spending_bar_budgeted_only")).toBe('["on"]');

    await user.click(toggle);
    expect(pieces()).toEqual(m.segments.map((s) => `${s.text}. Find in list`));
    expect(localStorage.getItem("spending_bar_budgeted_only")).toBe("[]");
  });

  it("toggling clears the selected piece; with it on, a no-budget row never matches Other", async () => {
    setup(<BudgetsScreen />, { script: serve("shapes") });
    const user = userEvent.setup();
    const m = month("shapes");
    const piece = await screen.findByRole("button", { name: `${m.segments[0]!.text}. Find in list` });
    await user.click(piece);
    expect(piece).toHaveAttribute("aria-pressed", "true");
    await user.click(screen.getByRole("switch", { name: golden.spendingBarText.onlyBudgeted }));
    expect(screen.queryAllByRole("button", { pressed: true })).toHaveLength(0);
    const other = m.budgetedSegments.find((s) => s.key === "other")!;
    await user.click(screen.getByRole("button", { name: `${other.text}. Find in list` }));
    const table = screen.getByRole("table", { name: "Category budgets, November 2026" });
    const row = (name: string) => within(table).getByRole("button", { name: `${name}: budget and transactions` }).closest("tr")!;
    expect(row("Gifts").className).toMatch(/faded/);
    expect(row("Gas & transit").className).not.toMatch(/faded/);
  });

  it("nothing budgeted spent: the empty line in place of the bar, the switch stays", async () => {
    localStorage.setItem("spending_bar_budgeted_only", '["on"]');
    setup(<BudgetsScreen />, { script: serve("budgetedNone") });
    const card = await screen.findByRole("region", { name: "Spending by category" });
    expect(within(card).getByText(golden.spendingBarText.budgetedEmpty)).toBeInTheDocument();
    expect(within(card).queryByRole("group", { name: "Spending by category" })).toBeNull();
    expect(within(card).getByText(month("budgetedNone").budgetedSpentText)).toBeInTheDocument();
    expect(within(card).getByRole("switch", { name: golden.spendingBarText.onlyBudgeted })).toHaveAttribute("aria-checked", "true");
  });

  it.each(["noBudgets", "allZero"])("%s: no switch, and the bar shows every category even if it was left on", async (name) => {
    localStorage.setItem("spending_bar_budgeted_only", '["on"]');
    setup(<BudgetsScreen />, { script: serve(name) });
    const card = await screen.findByRole("region", { name: "Spending by category" });
    expect(within(card).queryByRole("switch")).toBeNull();
    expect(pieces()).toEqual(month(name).segments.map((s) => `${s.text}. Find in list`));
  });
});

describe("Total budget card", () => {
  const month = (name: string) => golden.months.find((m) => m.name === name)!;
  const serve = (name: string): Script => (method, path) => (method === "GET" && path === "/v1/budgets/2026-11" ? { status: 200, body: month(name).budget } : undefined);

  it.each(["november", "over", "single", "singleSuffix", "shapes", "empty"])("%s: the golden words, read as one sentence", async (name) => {
    const t = month(name).totalBudget!;
    setup(<BudgetsScreen />, { script: serve(name) });
    const card = await screen.findByRole("region", { name: "Total budget" });
    expect(within(card).getByRole("heading", { level: 2, name: "Total budget" })).toBeInTheDocument();
    const bar = within(card).getByRole("meter", { name: t.barLabel });
    expect(bar).toHaveAttribute("aria-valuetext", t.barState);
    expect(bar).toHaveAttribute("aria-valuenow", String(Math.min(100, t.percent)));
    expect(within(card).getByText(t.accessibilityText)).toBeInTheDocument();
    // Verbatim, as a text node (a name with &, quotes and % shows as stored).
    expect(within(card).getByText(t.caption)).toBeInTheDocument();
    expect(within(card).getByText(t.leftText)).toBeInTheDocument();
    expect(within(card).getByText(t.spentText)).toBeInTheDocument();
    expect(within(card).getByText(t.ofText)).toBeInTheDocument();
  });

  it("over: the warning icon and Over by text, never color alone", async () => {
    setup(<BudgetsScreen />, { script: serve("over") });
    const card = await screen.findByRole("region", { name: "Total budget" });
    const over = within(card).getByText(month("over").totalBudget!.leftText);
    expect(over.parentElement!.querySelector("svg")).not.toBeNull();
  });

  it.each(["noBudgets", "allZero"])("%s: no card, the subtitle is days left only", async (name) => {
    setup(<BudgetsScreen />, { script: serve(name) });
    expect(await screen.findByText(month(name).daysLeftText!)).toBeInTheDocument();
    expect(screen.queryByRole("region", { name: "Total budget" })).toBeNull();
  });

  it("a past month: the card, and no days left", async () => {
    vi.setSystemTime(new Date("2026-12-01T15:00:00"));
    setup(<BudgetsScreen />, { params: "month=2026-11", script: serve("pastMonth") });
    await screen.findByRole("region", { name: "Total budget" });
    expect(screen.queryByText(/days left|Last day/)).toBeNull();
  });

  it("not on Saving or Bills", async () => {
    for (const view of ["saving", "bills"]) {
      const { qc } = setup(<BudgetsScreen />, { params: `view=${view}` });
      await act(async () => {});
      expect(screen.queryByRole("region", { name: "Total budget" })).toBeNull();
      qc.clear();
    }
  });
});

describe("Category panel: the month's latest purchases", () => {
  it("asks for what the budget counts, and its links open the category's month", async () => {
    const { requests } = setup(<BudgetsScreen />, { params: "category=cat-dining" });
    const panel = await screen.findByRole("complementary", { name: "Dining out budget" });
    const row = await within(panel).findByRole("link", { name: /Chipotle/ });
    expect(row).toHaveAttribute("href", "/budgets/category/?month=2026-11&category=cat-dining&tx=txn-chipotle");
    expect(within(panel).getByRole("link", { name: "All purchases" })).toHaveAttribute("href", "/budgets/category/?month=2026-11&category=cat-dining");
    const asked = requests.filter((r) => r.path === "/v1/transactions").map((r) => r.query);
    expect(asked).toEqual(["month=2026-11&category=cat-dining&spending=true&limit=50"]);
  });

  it("a split shows only this category's part", async () => {
    setup(<BudgetsScreen />, { params: "category=cat-household" });
    const panel = await screen.findByRole("complementary", { name: "Household budget" });
    const row = await within(panel).findByRole("link", { name: /Target/ });
    await waitFor(() => expect(row).toHaveTextContent("Part of $64.19 · rest in Kids & school"));
    expect(row).toHaveTextContent("$38.20");
  });
});

describe("The month switcher on an older month", () => {
  it("still steps back and forward, through January of that year", async () => {
    setup(<BudgetsScreen />, { params: "month=2021-02", script: (m, p) => (m === "GET" && p === "/v1/budgets/2021-02" ? { status: 200, body: { ...budget, month: "2021-02", daysLeft: null } } : undefined) });
    expect(await screen.findByRole("button", { name: "Previous month, January 2021" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Next month, March 2021" })).toBeEnabled();
  });
});

describe("Month override (category panel)", () => {
  const overridden = (cents: number): BudgetMonth => ({
    ...(budget as BudgetMonth),
    lines: budget.lines.map((l) => (l.categoryId === "cat-dining" ? { ...l, budgetCents: cents, remainingCents: cents - l.spentCents, status: "under", percent: 97 } : l)),
  });

  it("Enter saves November only; the server's month replaces the cached one; Restore puts the category's amount back", async () => {
    const { qc, requests } = setup(<BudgetsScreen />, {
      params: "category=cat-dining",
      script: (m, p) => (m === "PUT" && p === "/v1/budgets/2026-11/cat-dining" ? { status: 200, body: overridden(40000) } : m === "DELETE" ? { status: 200, body: budget } : undefined),
    });
    const user = userEvent.setup();
    const panel = await screen.findByRole("complementary", { name: "Dining out budget" });
    const field = within(panel).getByRole("textbox", { name: "November budget" });
    expect(field).toHaveValue("350.00");
    await user.clear(field);
    await user.type(field, "400{Enter}");
    await waitFor(() => expect(requests.find((r) => r.method === "PUT")?.body).toEqual({ amountCents: 40000 }));
    await waitFor(() => expect(qc.getQueryData<BudgetMonth>(budgetKeys.month("2026-11"))!.lines.find((l) => l.categoryId === "cat-dining")!.budgetCents).toBe(40000));
    expect(await within(panel).findByText("$10.60 left · 97% of budget")).toBeInTheDocument();
    await user.click(await within(panel).findByRole("button", { name: "Restore $350" }));
    await waitFor(() => expect(requests.some((r) => r.method === "DELETE" && r.path === "/v1/budgets/2026-11/cat-dining")).toBe(true));
    await waitFor(() => expect(within(panel).getByRole("textbox", { name: "November budget" })).toHaveValue("350.00"));
  });

  it("a failed save puts the field back and says why (.message)", async () => {
    const reply = deferred();
    setup(<BudgetsScreen />, { params: "category=cat-dining", script: (m) => (m === "PUT" ? reply.promise : undefined) });
    const user = userEvent.setup();
    const panel = await screen.findByRole("complementary", { name: "Dining out budget" });
    const field = within(panel).getByRole("textbox", { name: "November budget" });
    await user.clear(field);
    await user.type(field, "400{Enter}");
    expect(field).toHaveValue("400");
    await act(async () => reply.resolve({ status: 500, body: { code: "internal", message: "Boom", field: null } }));
    await waitFor(() => expect(field).toHaveValue("350.00"));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
  });

  it("a saved override refetches the other cached months (rollover carry-in) and Overview, not the one it replaced", async () => {
    const { qc } = setup(<BudgetsScreen />, {
      params: "category=cat-dining",
      script: (m) => (m === "PUT" ? { status: 200, body: overridden(40000) } : undefined),
    });
    qc.setQueryData(budgetKeys.month("2026-12"), { ...budget, month: "2026-12" });
    qc.setQueryData(["overview", "2026-10"], overview);
    const user = userEvent.setup();
    const panel = await screen.findByRole("complementary", { name: "Dining out budget" });
    const field = within(panel).getByRole("textbox", { name: "November budget" });
    await user.clear(field);
    await user.type(field, "400{Enter}");
    await waitFor(() => expect(qc.getQueryState(budgetKeys.month("2026-12"))!.isInvalidated).toBe(true));
    expect(qc.getQueryState(budgetKeys.month("2026-11"))!.isInvalidated).toBe(false);
    expect(qc.getQueryData<BudgetMonth>(budgetKeys.month("2026-11"))!.lines.find((l) => l.categoryId === "cat-dining")!.budgetCents).toBe(40000);
    expect(qc.getQueryState(["overview", "2026-10"])!.isInvalidated).toBe(true);
  });

  it("closing the panel while a save fails still says why", async () => {
    const reply = deferred();
    const { requests, rerender } = setup(<BudgetsScreen />, { params: "category=cat-dining", script: (m) => (m === "PUT" ? reply.promise : undefined) });
    // Close drops ?category= (the URL is the state): the panel goes as the router says.
    holder.replace.mockImplementation(() => {
      holder.params = new URLSearchParams();
    });
    const user = userEvent.setup();
    const panel = await screen.findByRole("complementary", { name: "Dining out budget" });
    const field = within(panel).getByRole("textbox", { name: "November budget" });
    await user.clear(field);
    await user.type(field, "400");
    // Clicking Close blurs the field (that's the save), then closes the panel.
    await user.click(within(panel).getByRole("button", { name: "Close" }));
    expect(requests.some((r) => r.method === "PUT")).toBe(true);
    expect(holder.replace).toHaveBeenCalledWith("/budgets/", { scroll: false });
    rerender(<BudgetsScreen />);
    expect(screen.queryByRole("complementary", { name: "Dining out budget" })).toBeNull();
    await act(async () => reply.resolve({ status: 500, body: { code: "internal", message: "Boom", field: null } }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
  });

  it("an amount that isn't one is flagged, not sent", async () => {
    const { requests } = setup(<BudgetsScreen />, { params: "category=cat-dining" });
    const user = userEvent.setup();
    const panel = await screen.findByRole("complementary", { name: "Dining out budget" });
    const field = within(panel).getByRole("textbox", { name: "November budget" });
    await user.clear(field);
    await user.type(field, "abc{Enter}");
    expect(await within(panel).findByText("Enter an amount like 250 or 49.99.")).toBeInTheDocument();
    expect(requests.some((r) => r.method === "PUT")).toBe(false);
  });
});

describe("Edit budgets", () => {
  it("the total follows what's typed; Save sends what changed and goes back to the month", async () => {
    const { requests } = setup(<BudgetEditScreen />, {
      params: "month=2026-11",
      script: (m, p, body) => (m === "PATCH" ? { status: 200, body: { ...categories.find((c) => p.endsWith(c.id))!, ...(body as object) } } : undefined),
    });
    const user = userEvent.setup();
    const groceries = await screen.findByRole("textbox", { name: "Monthly budget for Groceries" });
    expect(screen.getByText(golden.typedTotals[0]!.totalText)).toBeInTheDocument();
    await user.clear(groceries);
    await user.type(groceries, "950");
    expect(screen.getByText("$2,850.00")).toBeInTheDocument();
    const dining = screen.getByRole("textbox", { name: "Monthly budget for Dining out" });
    await user.clear(dining);
    expect(screen.getByRole("switch", { name: "Rollover for Dining out. Not available without a budget" })).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Save budgets" }));
    await waitFor(() => expect(holder.push).toHaveBeenCalledWith("/budgets/"));
    expect(requests.filter((r) => r.method === "PATCH").map((r) => [r.path, r.body])).toEqual([
      ["/v1/categories/cat-groceries", { monthlyBudgetCents: 95000 }],
      ["/v1/categories/cat-dining", { clearBudget: true }],
    ]);
    expect(await screen.findByText("Budgets saved.")).toBeInTheDocument();
  });

  it("a bad amount is highlighted and nothing is sent", async () => {
    const { requests } = setup(<BudgetEditScreen />);
    const user = userEvent.setup();
    const gas = await screen.findByRole("textbox", { name: "Monthly budget for Gas & transit" });
    await user.clear(gas);
    await user.type(gas, "-5");
    await user.click(screen.getByRole("button", { name: "Save budgets" }));
    expect(await screen.findByText("Fix the highlighted amounts.")).toBeInTheDocument();
    expect(gas).toHaveAttribute("aria-invalid", "true");
    expect(gas).toHaveFocus();
    expect(requests.some((r) => r.method === "PATCH")).toBe(false);
  });

  it("a failed save keeps the saved rows, puts the rest back, and stays", async () => {
    const reply = deferred();
    // The server's categories: the Groceries save lands, Dining out's fails.
    const server = structuredClone(categories);
    const { qc } = setup(<BudgetEditScreen />, {
      script: (m, p, body) => {
        if (m === "GET" && p === "/v1/categories") return { status: 200, body: server };
        if (m === "PATCH" && p.endsWith("cat-groceries")) {
          Object.assign(server[0]!, body);
          return { status: 200, body: server[0] };
        }
        return m === "PATCH" ? reply.promise : undefined;
      },
    });
    const user = userEvent.setup();
    const groceries = await screen.findByRole("textbox", { name: "Monthly budget for Groceries" });
    await user.clear(groceries);
    await user.type(groceries, "950");
    const dining = screen.getByRole("textbox", { name: "Monthly budget for Dining out" });
    await user.clear(dining);
    await user.type(dining, "400");
    await user.click(screen.getByRole("button", { name: "Save budgets" }));
    const cat = (id: string) => qc.getQueryData<Category[]>(setupKeys.categories)!.find((c) => c.id === id)!;
    // Optimistic: both show at once.
    await waitFor(() => expect(cat("cat-dining").monthlyBudgetCents).toBe(40000));
    await act(async () => reply.resolve({ status: 503 }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(cat("cat-groceries").monthlyBudgetCents).toBe(95000);
    expect(cat("cat-dining").monthlyBudgetCents).toBe(35000);
    expect(holder.push).not.toHaveBeenCalled();
    expect(dining).toHaveValue("400");
  });
});
