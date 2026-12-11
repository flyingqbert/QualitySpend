import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import budget from "../../../test/fixtures/budget-2026-11.json";
import categories from "../../../test/fixtures/categories.json";
import days from "../../../test/fixtures/category-days-2026-11.json";
import connections from "../../../test/fixtures/connections.json";
import fixture from "../../../test/fixtures/transactions.json";
import type { Api, ApiPaths } from "@/api/client";
import { budgetKeys } from "@/data/budgets";
import { SPENDING_CHART } from "@/display";
import { setSpendingGraph } from "@/features/spent/spendingGraph";
import { ToastProvider } from "@/ui";
import { CategoryMonthScreen } from "./CategoryMonthScreen";

/**
 * One category's month against the typed client over a scripted fetch: the budget, graph and purchases the server
 * counts, a split's part, the states (loading, error, stale, empty, no budget, future, unknown category), paging, the
 * list following the totals, the saved graph, and a purchase opening and closing here.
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
  usePathname: () => "/budgets/category/",
  useRouter: () => ({ push: holder.push, replace: holder.replace }),
}));

type Reply = { status: number; body?: unknown } | "hang";
type Script = (path: string, query: URLSearchParams) => Reply | undefined;
const boom: Reply = { status: 500, body: { code: "internal", message: "Boom", field: null } };
const NO_DAYS = { totalsCents: [], previousTotalsCents: [] };

let onIntersect: (() => void) | null = null;

function setup(params: string, script: Script = () => undefined) {
  holder.params = new URLSearchParams(params);
  holder.push.mockReset();
  holder.replace.mockReset();
  onIntersect = null;
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  vi.stubGlobal("IntersectionObserver", class {
    constructor(cb: (e: { isIntersecting: boolean }[]) => void) {
      onIntersect = () => cb([{ isIntersecting: true }]);
    }
    observe() {}
    disconnect() {}
  });
  // A desktop wide enough for the detail beside the list.
  vi.stubGlobal("matchMedia", (q: string) => ({ matches: q.includes("min-width"), addEventListener() {}, removeEventListener() {} }));
  const requests: { path: string; query: string }[] = [];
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
      const q = url.searchParams;
      requests.push({ path, query: q.toString() });
      const cat = q.get("category");
      const month = /^\/v1\/budgets\/([^/]+)$/.exec(path)?.[1];
      const dayPath = /^\/v1\/budgets\/([^/]+)\/([^/]+)\/days$/.exec(path);
      const reply: Reply =
        script(path, q) ??
        (month
          ? { status: 200, body: month === "2026-11" ? budget : { ...budget, month, daysLeft: null, lines: budget.lines.map((l) => ({ ...l, spentCents: 0, remainingCents: l.budgetCents, percent: 0, status: "under" })) } }
          : dayPath
            ? { status: 200, body: dayPath[1] === "2026-11" ? (days as Record<string, unknown>)[dayPath[2]!] : NO_DAYS }
            : path === "/v1/categories"
              ? { status: 200, body: categories }
              : path === "/v1/labels"
                ? { status: 200, body: [] }
                : path === "/v1/connections"
                  ? { status: 200, body: connections }
                  : path === "/v1/transactions"
                    ? { status: 200, body: { items: fixture.items.filter((t) => t.date.startsWith(q.get("month")!) && (t.splits.length ? t.splits.some((s) => s.categoryId === cat) : t.categoryId === cat)), nextCursor: null } }
                    : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      if (reply === "hang") return new Promise<Response>(() => {});
      return new Response(JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  const tree = () => (
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <CategoryMonthScreen />
      </ToastProvider>
    </QueryClientProvider>
  );
  const r = render(tree());
  return { qc, requests, rerender: () => r.rerender(tree()) };
}

const listRequests = (requests: { path: string; query: string }[]) => requests.filter((r) => r.path === "/v1/transactions").map((r) => r.query);

beforeEach(() => {
  localStorage.clear();
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-28T15:00:00"));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("a category's month", () => {
  it("over budget: the budget, the graph and the purchases that make it up, by day", async () => {
    const { requests } = setup("month=2026-11&category=cat-dining");
    expect(await screen.findByRole("heading", { level: 1, name: "Dining out" })).toBeInTheDocument();
    const card = screen.getByRole("region", { name: "Spent in November 2026" });
    for (const text of ["$389.40", "of $350", "2 days left", "111% of budget", "Over by $39.40"]) expect(within(card).getByText(text)).toBeInTheDocument();
    expect(within(card).getByRole("meter", { name: "Dining out budget" })).toHaveAttribute("aria-valuetext", "Over by $39.40, 111% of budget");
    expect(within(card).getByRole("slider")).toHaveAccessibleName(/^Running total for November, \$389\.40/);
    expect(screen.getAllByRole("heading", { level: 2 }).map((h) => h.textContent)).toEqual(["Spent in November 2026", "Yesterday · Fri, Nov 27", "Sat, Nov 21"]);
    expect(listRequests(requests)).toEqual(["month=2026-11&category=cat-dining&spending=true&limit=50"]);
    // No search and no filters.
    expect(screen.queryByRole("searchbox")).toBeNull();
    expect(screen.getByRole("link", { name: "Back to budgets" })).toHaveAttribute("href", "/budgets/");
  });

  it("a split shows only this category's part, and is read that way", async () => {
    setup("month=2026-11&category=cat-household");
    const row = await screen.findByRole("listitem", { name: /^Target, / });
    await waitFor(() => expect(row).toHaveAccessibleName(/^Target, Part of \$64\.19 · rest in Kids & school, Split · 2, .*\$38\.20$/));
    expect(row).toHaveTextContent("$38.20");
  });

  it("back goes to Budgets on the same month", async () => {
    setup("month=2026-10&category=cat-dining");
    expect(await screen.findByRole("heading", { name: "No purchases" })).toBeInTheDocument();
    expect(screen.getByText("Nothing in Dining out for October 2026.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to budgets" })).toHaveAttribute("href", "/budgets/?month=2026-10");
  });

  it("from Overview's Top categories, back goes to Overview on the same month", async () => {
    setup("month=2026-10&category=cat-dining&from=overview");
    expect(await screen.findByRole("heading", { name: "No purchases" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to Overview" })).toHaveAttribute("href", "/?month=2026-10");
    expect(screen.queryByRole("link", { name: "Back to budgets" })).toBeNull();
  });

  it("a month to come: its budget, no graph or gear, nothing yet", async () => {
    setup("month=2026-12&category=cat-dining");
    expect(await screen.findByRole("heading", { name: "No purchases yet" })).toBeInTheDocument();
    expect(screen.getByText("$350.00 left")).toBeInTheDocument();
    expect(screen.queryByRole("slider")).toBeNull();
    expect(screen.queryByRole("button", { name: SPENDING_CHART.settingsA11y })).toBeNull();
  });

  it("no budget: track only, without a bar; a carried-over amount says so", async () => {
    const line = budget.lines.find((l) => l.categoryId === "cat-dining")!;
    const month = (l: object) => ({ status: 200, body: { ...budget, lines: [{ ...line, ...l }] } });
    const { qc } = setup("month=2026-11&category=cat-dining", (p) => (p === "/v1/budgets/2026-11" ? month({ budgetCents: null, remainingCents: null, status: "no_budget", percent: null }) : undefined));
    expect(await screen.findByText("Track only · no budget")).toBeInTheDocument();
    expect(screen.queryByRole("meter")).toBeNull();
    act(() => void qc.setQueryData(budgetKeys.month("2026-11"), month({ carryInCents: 5000, remainingCents: 1060, status: "under", percent: 97 }).body));
    expect(await screen.findByText("Includes $50.00 carried over")).toBeInTheDocument();
  });
});

describe("states", () => {
  it("waits for the list, the budget and the graph before the first draw", async () => {
    setup("month=2026-11&category=cat-dining", (p) => (p.endsWith("/days") ? "hang" : undefined));
    expect(await screen.findByRole("heading", { level: 1, name: "Dining out" })).toBeInTheDocument();
    expect(screen.getByRole("status", { name: "Loading purchases" })).toBeInTheDocument();
  });

  it("the list failed: the error, and Try again loads everything", async () => {
    let fail = true;
    setup("month=2026-11&category=cat-dining", (p) => (fail && p === "/v1/transactions" ? boom : undefined));
    const again = await screen.findByRole("button", { name: "Try again" });
    fail = false;
    await userEvent.setup().click(again);
    expect(await screen.findByRole("listitem", { name: /^Chipotle, / })).toBeInTheDocument();
  });

  it("only the graph failed: a banner over the budget and the purchases", async () => {
    setup("month=2026-11&category=cat-dining", (p) => (p.endsWith("/days") ? boom : undefined));
    expect(await screen.findByRole("listitem", { name: /^Chipotle, / })).toBeInTheDocument();
    expect(screen.getByText("Couldn't load. Try again.")).toBeInTheDocument();
    expect(screen.getByText("Over by $39.40")).toBeInTheDocument();
    expect(screen.queryByRole("slider")).toBeNull();
  });

  it.each(["month=2026-11", "month=2026-11&category=gone"])("no such category (%s)", async (params) => {
    setup(params, (p) => (p.endsWith("/days") ? { status: 404, body: { code: "not_found", message: "Not found", field: null } } : undefined));
    expect(await screen.findByRole("heading", { name: "Category not found" })).toBeInTheDocument();
  });
});

describe("the list", () => {
  it("pages through more rows", async () => {
    const page = (id: string, next: string | null) => ({ status: 200, body: { items: [{ ...fixture.items.find((t) => t.id === "txn-chipotle")!, id, merchant: id }], nextCursor: next } });
    const { requests } = setup("month=2026-11&category=cat-dining", (p, q) => (p === "/v1/transactions" ? (q.get("cursor") ? page("Second", null) : page("First", "c1")) : undefined));
    expect(await screen.findByRole("listitem", { name: /^First, / })).toBeInTheDocument();
    act(() => onIntersect!());
    expect(await screen.findByRole("listitem", { name: /^Second, / })).toBeInTheDocument();
    expect(listRequests(requests)[1]).toBe("month=2026-11&category=cat-dining&spending=true&limit=50&cursor=c1");
  });

  it("reloads when the totals change (a purchase filed here elsewhere), not when they come back the same", async () => {
    let total = 38940;
    const { qc, requests } = setup("month=2026-11&category=cat-dining", (p) => (p.endsWith("/days") ? { status: 200, body: { totalsCents: [0, total], previousTotalsCents: [] } } : undefined));
    await screen.findByRole("listitem", { name: /^Chipotle, / });
    await act(() => qc.invalidateQueries({ queryKey: budgetKeys.all }));
    expect(listRequests(requests)).toHaveLength(1);
    total = 40000;
    await act(() => qc.invalidateQueries({ queryKey: budgetKeys.all }));
    await waitFor(() => expect(listRequests(requests)).toHaveLength(2));
  });
});

describe("the graph", () => {
  it("is Overview's saved choice, and a pick here saves it", async () => {
    setSpendingGraph("daily");
    setup("month=2026-11&category=cat-dining");
    expect(await screen.findByRole("slider")).toHaveAccessibleName(/^Spending per day in November/);
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: SPENDING_CHART.settingsA11y }));
    await user.click(screen.getByRole("radio", { name: /^No graph/ }));
    await waitFor(() => expect(screen.queryByRole("slider")).toBeNull());
    expect(localStorage.getItem("spending_graph")).toBe('["none"]');
  });
});

describe("opening a purchase", () => {
  it("opens the transaction detail here; closing it returns to the list", async () => {
    const { rerender } = setup("month=2026-11&category=cat-dining");
    holder.replace.mockImplementation((url: string) => {
      holder.params = new URL(url, "http://web.test").searchParams;
    });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("listitem", { name: /^Chipotle, / }));
    expect(holder.replace).toHaveBeenLastCalledWith("/budgets/category/?month=2026-11&category=cat-dining&tx=txn-chipotle", { scroll: false });
    rerender();
    const pane = await screen.findByRole("complementary", { name: "Transaction details" });
    await user.click(within(pane).getByRole("button", { name: /^Close/ }));
    expect(holder.replace).toHaveBeenLastCalledWith("/budgets/category/?month=2026-11&category=cat-dining", { scroll: false });
    rerender();
    expect(screen.queryByRole("complementary", { name: "Transaction details" })).toBeNull();
    expect(screen.getByRole("listitem", { name: /^Chipotle, / })).toHaveFocus();
  });
});
