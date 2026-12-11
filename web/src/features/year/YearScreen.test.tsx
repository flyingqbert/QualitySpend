import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import overview from "../../../test/fixtures/overview-2026-11.json";
import years from "../../../test/fixtures/spending-years.json";
import golden from "../../../test/golden/year-review.json";
import type { Api, ApiPaths } from "@/api/client";
import { overviewKeys } from "@/data/overview";
import { OverviewScreen } from "@/features/overview/OverviewScreen";
import { ToastProvider } from "@/ui";
import { shownYear, YearScreen } from "./YearScreen";

/**
 * Year in review against the typed client over a scripted fetch (words from the golden JSON), and Overview's side of it:
 * the calendar button, an older month from a card, and what its Top categories card still links to.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, params: new URLSearchParams(), push: vi.fn() }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ isPreparing: () => false, usePlaidLink: () => ({ link() {}, fix() {}, preparing: null }) }));
vi.mock("next/link", () => ({
  default: ({ href, children, ...rest }: { href: string; children: ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));
vi.mock("next/navigation", () => ({ useSearchParams: () => holder.params, usePathname: () => "/year/", useRouter: () => ({ push: holder.push, replace: vi.fn() }) }));

type Reply = { status: number; body?: unknown } | "hang";

function setup(screenUi: ReactNode, params: string, script: (path: string) => Reply | undefined = () => undefined) {
  holder.params = new URLSearchParams(params);
  holder.push.mockReset();
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  vi.stubGlobal("matchMedia", () => ({ matches: false, addEventListener() {}, removeEventListener() {} }));
  const requests: string[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const url = new URL(req.url);
      requests.push(url.pathname + url.search);
      const year = years.find((y) => url.pathname === `/v1/spending/years/${y.year}`);
      const reply: Reply =
        script(url.pathname) ??
        (year
          ? { status: 200, body: year }
          : url.pathname === "/v1/overview"
            ? { status: 200, body: { ...overview, month: url.searchParams.get("month") } }
            : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      if (reply === "hang") return new Promise<Response>(() => {});
      return new Response(JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const tree = (ui: ReactNode) => (
    <QueryClientProvider client={qc}>
      <ToastProvider>{ui}</ToastProvider>
    </QueryClientProvider>
  );
  const r = render(tree(screenUi));
  return { qc, requests, rerender: (ui: ReactNode) => r.rerender(tree(ui)) };
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-28T15:00:00"));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const caseNamed = (name: string) => golden.years.find((y) => y.case === name)!;

describe("Year in review", () => {
  it("this year: the total and twelve cards; a started month opens Overview on it, one to come isn't a link", async () => {
    const c = caseNamed("this year");
    setup(<YearScreen />, "year=2026");
    expect(await screen.findByText(c.total)).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: c.heading })).toBeInTheDocument();
    const grid = screen.getByRole("list", { name: "Year in review" });
    expect(within(grid).getAllByRole("listitem")).toHaveLength(12);
    const links = within(grid).getAllByRole("link");
    expect(links.map((a) => a.getAttribute("aria-label"))).toEqual(c.months.filter((m) => m.canOpen).map((m) => m.accessibilityText));
    expect(links[0]).toHaveAttribute("href", "/?month=2026-01");
    expect(links.at(-1)).toHaveAttribute("href", "/");
    expect(within(grid).getByText("December 2026, not started yet")).toBeInTheDocument();
  });

  it("shows the server's total, not the sum of the cards", async () => {
    const c = caseNamed("a future-dated purchase");
    setup(<YearScreen />, "year=2026", (p) => (p === "/v1/spending/years/2026" ? { status: 200, body: { ...c.year, totalSpentCents: 123456 } } : undefined));
    expect(await screen.findByText("$1,234.56")).toBeInTheDocument();
  });

  it("a year without spending says so", async () => {
    const c = caseNamed("nothing spent");
    setup(<YearScreen />, "year=2024", (p) => (p === "/v1/spending/years/2024" ? { status: 200, body: c.year } : undefined));
    expect(await screen.findByText(c.emptyText!)).toBeInTheDocument();
  });

  it("the arrows go between the first year with spending and this one, and stay on while the next year loads", async () => {
    const { rerender } = setup(<YearScreen />, "year=2026&month=2026-10", (p) => (p === "/v1/spending/years/2025" ? "hang" : undefined));
    await screen.findByText(caseNamed("this year").total);
    expect(screen.getByRole("button", { name: "Next year" })).toBeDisabled();
    await userEvent.setup().click(screen.getByRole("button", { name: "Previous year, 2025" }));
    expect(holder.push).toHaveBeenCalledWith("/year/?year=2025&month=2026-10", { scroll: false });
    holder.params = new URLSearchParams("year=2025&month=2026-10");
    rerender(<YearScreen />);
    expect(screen.getByRole("status", { name: "Loading year" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Next year, 2026" })).toBeEnabled();
    // 2025 is the first year with spending.
    expect(screen.getByRole("button", { name: "Previous year" })).toBeDisabled();
  });

  it("back goes to Overview on the month it came from", async () => {
    const { rerender } = setup(<YearScreen />, "year=2026&month=2026-10");
    expect(screen.getByRole("link", { name: "Back to Overview" })).toHaveAttribute("href", "/?month=2026-10");
    holder.params = new URLSearchParams("year=2026");
    rerender(<YearScreen />);
    expect(screen.getByRole("link", { name: "Back to Overview" })).toHaveAttribute("href", "/");
    await screen.findByText(caseNamed("this year").total);
  });

  it("a failed load offers Try again; a failed reload keeps the year under a banner", async () => {
    let fail = true;
    const { qc } = setup(<YearScreen />, "year=2026", () => (fail ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined));
    const again = await screen.findByRole("button", { name: "Try again" });
    fail = false;
    await userEvent.setup().click(again);
    expect(await screen.findByText(caseNamed("this year").total)).toBeInTheDocument();
    fail = true;
    // What every edit and sync refetches.
    await qc.invalidateQueries({ queryKey: overviewKeys.all });
    expect(await screen.findByText("Couldn't load. Try again.")).toBeInTheDocument();
    expect(screen.getByText(caseNamed("this year").total)).toBeInTheDocument();
  });

  it.each([[null, 2026], ["2025", 2025], ["2027", 2026], ["26", 2026], ["0001", 2026], ["nope", 2026]])("?year=%s shows %i", (param, year) => {
    expect(shownYear(param, 2026)).toBe(year);
  });
});

describe("Overview", () => {
  it("the calendar button opens the year of the month shown", async () => {
    const { rerender } = setup(<OverviewScreen />, "");
    expect(screen.getByRole("link", { name: "Year in review" })).toHaveAttribute("href", "/year/?year=2026");
    holder.params = new URLSearchParams("month=2025-03");
    rerender(<OverviewScreen />);
    expect(screen.getByRole("link", { name: "Year in review" })).toHaveAttribute("href", "/year/?year=2025&month=2025-03");
    await screen.findByRole("heading", { name: "Spent in March" });
  });

  it("shows a month older than the picker's year, and can step from it", async () => {
    const { requests } = setup(<OverviewScreen />, "month=2025-03");
    expect(await screen.findByRole("heading", { name: "Spent in March" })).toBeInTheDocument();
    expect(requests.filter((r) => r.startsWith("/v1/overview"))).toEqual(["/v1/overview?month=2025-03"]);
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Previous month, February 2025" }));
    expect(holder.push).toHaveBeenLastCalledWith("/?month=2025-02", { scroll: false });
    await user.click(screen.getByRole("button", { name: "Next month, April 2025" }));
    expect(holder.push).toHaveBeenLastCalledWith("/?month=2025-04", { scroll: false });
  });

  it("See all budgets opens Spending on the month shown; a top category opens its month, back to Overview", async () => {
    setup(<OverviewScreen />, "month=2026-10");
    // No ?view=: Budgets shows Spending.
    await waitFor(() => expect(screen.getByRole("link", { name: "See all budgets" })).toHaveAttribute("href", "/budgets/?month=2026-10"));
    expect(screen.getByRole("link", { name: /^Dining out, / })).toHaveAttribute("href", "/budgets/category/?month=2026-10&category=cat-dining&from=overview");
  });
});
