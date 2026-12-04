import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import budget from "../../../test/fixtures/budget-2026-11.json";
import categories from "../../../test/fixtures/categories.json";
import connections from "../../../test/fixtures/connections.json";
import labels from "../../../test/fixtures/labels.json";
import rules from "../../../test/fixtures/rules.json";
import fixture from "../../../test/fixtures/transactions.json";
import goalsFixture from "../../../test/fixtures/goals.json";
import createClient from "openapi-fetch";
import type { Api, ApiPaths } from "@/api/client";
import type { Goal } from "@/data/goals";
import { txKeys, type TxnPages } from "@/data/txnCache";
import { EMPTY_FILTER, type Txn } from "@/data/txnFilter";
import { ToastProvider } from "@/ui";
import { TransactionDetail } from "./TransactionDetail";

/**
 * PLAN §10 P1: a failed write restores the row in every cached list; a saved one offers Undo. The API is the typed
 * openapi-fetch client over a scripted fetch, so the requests are the real ones (headers and 401 handling are
 * client.test.ts's job). jsdom's AbortSignal isn't Node's, so requests here drop the query's signal.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, push: vi.fn() }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: holder.push, back: vi.fn(), replace: vi.fn() }) }));

const rows = fixture.items as Txn[];
const byId = (id: string) => rows.find((t) => t.id === id)!;
const goals = goalsFixture as unknown as Goal[];

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;

const ALL = txKeys.list(EMPTY_FILTER);
const DINING = txKeys.list({ ...EMPTY_FILTER, category: ["cat-dining"] });
const REVIEW = txKeys.list({ ...EMPTY_FILTER, review: true });

function setup(script: Script, { id = "txn-chipotle", wide = true }: { id?: string; wide?: boolean } = {}) {
  holder.push.mockReset();
  vi.stubGlobal("matchMedia", (q: string) => ({ matches: q.includes("min-width: 640px") ? wide : false, addEventListener() {}, removeEventListener() {} }));
  const requests: { method: string; path: string; body: unknown }[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      requests.push({ method: req.method, path, body });
      const reply: Reply = (await script(req.method, path, body)) ??
        (req.method === "GET" && path === "/v1/categories"
          ? { status: 200, body: categories }
          : req.method === "GET" && path === "/v1/labels"
            ? { status: 200, body: labels }
            : req.method === "GET" && path === "/v1/connections"
              ? { status: 200, body: connections }
              : req.method === "GET" && path === "/v1/budgets/2026-11"
                ? { status: 200, body: budget }
                : req.method === "GET" && path === "/v1/rules"
                  ? { status: 200, body: rules }
                  : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });

  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  const page = (items: Txn[]): TxnPages => ({ pages: [{ items, nextCursor: null }], pageParams: [null] });
  qc.setQueryData(ALL, page(rows));
  qc.setQueryData(DINING, page(rows.filter((t) => t.categoryId === "cat-dining")));
  qc.setQueryData(REVIEW, page(rows.filter((t) => t.needsReview)));
  qc.setQueryData(txKeys.reviewQueue, page(rows.filter((t) => t.needsReview)));

  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={qc}>
      <ToastProvider>{children}</ToastProvider>
    </QueryClientProvider>
  );
  render(<TransactionDetail id={id} usage={new Map()} onClose={() => {}} />, { wrapper });
  const listRow = (key: readonly unknown[]) => qc.getQueryData<TxnPages>(key)!.pages[0]!.items.find((t) => t.id === "txn-chipotle");
  return { qc, requests, listRow };
}

const deferred = () => {
  let resolve!: (r: Reply) => void;
  const promise = new Promise<Reply>((res) => (resolve = res));
  return { promise, resolve };
};

describe("TransactionDetail writes", () => {
  beforeEach(() => vi.useRealTimers());

  it("a failed categorize patches every list at once, then restores the row everywhere and says why", async () => {
    const reply = deferred();
    const { qc, listRow, requests } = setup((method, path) => (method === "PATCH" && path === "/v1/transactions/txn-chipotle" ? reply.promise : undefined));

    const user = userEvent.setup();
    const picker = await screen.findByRole("radiogroup", { name: "Category" });
    await user.click(await within(picker).findByRole("radio", { name: /Groceries/ }));

    // Optimistic: filed in the all and review lists and the detail; gone from the Dining out list.
    await waitFor(() => expect(listRow(ALL)?.categoryId).toBe("cat-groceries"));
    expect(listRow(ALL)?.categorySource).toBe("manual");
    expect(listRow(REVIEW)?.categoryId).toBe("cat-groceries");
    expect(listRow(txKeys.reviewQueue)?.categoryId).toBe("cat-groceries");
    expect(listRow(DINING)).toBeUndefined();
    expect(qc.getQueryData<Txn>(txKeys.one("txn-chipotle"))?.categoryId).toBe("cat-groceries");
    expect(within(picker).getByRole("radio", { name: /Groceries/ })).toHaveAttribute("aria-checked", "true");

    await act(async () => reply.resolve({ status: 500, body: { code: "internal", message: "boom", field: null } }));

    // Rolled back in every list, at its old place, and the save message (not the load one) is shown.
    await waitFor(() => expect(listRow(ALL)).toEqual(byId("txn-chipotle")));
    expect(listRow(REVIEW)).toEqual(byId("txn-chipotle"));
    expect(listRow(txKeys.reviewQueue)).toEqual(byId("txn-chipotle"));
    expect(qc.getQueryData<TxnPages>(DINING)!.pages[0]!.items.map((t) => t.id)).toEqual(["txn-chipotle", "txn-caribou"]);
    expect(qc.getQueryData<Txn>(txKeys.one("txn-chipotle"))).toEqual(byId("txn-chipotle"));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(within(picker).getByRole("radio", { name: /Dining out/ })).toHaveAttribute("aria-checked", "true");
    expect(requests.filter((r) => r.method === "PATCH")).toHaveLength(1);
  });

  it("a saved categorize offers Undo, which restores the row exactly (category source included)", async () => {
    const filed = { ...byId("txn-chipotle"), categoryId: "cat-groceries", categorySource: "manual" };
    const { listRow, requests } = setup((method, path) => {
      if (method === "PATCH" && path === "/v1/transactions/txn-chipotle") return { status: 200, body: filed };
      if (method === "POST" && path === "/v1/transactions/restore") return { status: 200, body: { restored: 1, skipped: 0, items: [byId("txn-chipotle")] } };
      return undefined;
    });
    const user = userEvent.setup();
    const picker = await screen.findByRole("radiogroup", { name: "Category" });
    await user.click(await within(picker).findByRole("radio", { name: /Groceries/ }));

    expect(await screen.findByText("Chipotle filed under Groceries.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "PATCH")?.body).toEqual({ categoryId: "cat-groceries" });
    expect(listRow(DINING)).toBeUndefined();

    await user.click(screen.getByRole("button", { name: "Undo" }));
    await waitFor(() => expect(listRow(ALL)).toEqual(byId("txn-chipotle")));
    expect(requests.find((r) => r.path === "/v1/transactions/restore")?.body).toEqual({
      items: [{ id: "txn-chipotle", categoryId: "cat-dining", categorySource: "plaid", ruleId: null, excluded: false, needsReview: true, labelIds: [] }],
    });
  });

  it("Always categorize creates a Merchant-is rule applied to past purchases", async () => {
    const filed = { ...byId("txn-chipotle"), categoryId: "cat-groceries", categorySource: "manual" };
    const { requests } = setup((method, path) => {
      if (method === "PATCH") return { status: 200, body: filed };
      if (method === "POST" && path === "/v1/rules") return { status: 201, body: { rule: { ...rules[0], id: "rule-new", field: "merchant", op: "is", value: "Chipotle", categoryId: "cat-groceries" }, applied: null } };
      return undefined;
    });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("checkbox", { name: "Always categorize Chipotle as Dining out" }));
    await user.click(within(screen.getByRole("radiogroup", { name: "Category" })).getByRole("radio", { name: /Groceries/ }));
    expect(await screen.findByText("Chipotle filed under Groceries. Rule added.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "POST" && r.path === "/v1/rules")?.body).toEqual({ field: "merchant", op: "is", value: "Chipotle", categoryId: "cat-groceries", applyToPast: true });
  });

  it("a new label is created and applied; Leave out of budgets saves with Undo", async () => {
    const { listRow, requests } = setup((method, path, body) => {
      if (method === "POST" && path === "/v1/labels") return { status: 201, body: { id: "label-new", name: (body as { name: string }).name } };
      if (method === "PATCH") return { status: 200, body: { ...byId("txn-chipotle"), ...(body as object) } };
      return undefined;
    });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Add label" }));
    const dialog = await screen.findByRole("dialog", { name: "Labels" });
    await user.type(within(dialog).getByRole("textbox", { name: "New label" }), "Gift");
    await user.click(within(dialog).getByRole("button", { name: "Add label" }));
    await waitFor(() => expect(listRow(ALL)?.labelIds).toEqual(["label-new"]));
    expect(requests.find((r) => r.method === "PATCH")?.body).toEqual({ labelIds: ["label-new"] });
    await user.keyboard("{Escape}");

    await user.click(screen.getByRole("switch", { name: "Leave out of budgets" }));
    expect(await screen.findByText("Chipotle left out of budgets.")).toBeInTheDocument();
    expect(requests.filter((r) => r.method === "PATCH").at(-1)?.body).toEqual({ excluded: true });
  });

  it("Split transaction: a dialog from 640px with the live balance; a phone opens the split page", async () => {
    setup(() => undefined);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: /Split transaction Divide \$23\.85 across categories/ }));
    const dialog = await screen.findByRole("dialog", { name: "Split" });
    expect(within(dialog).getByRole("status")).toHaveTextContent("Choose a category for line 2");
    expect(within(dialog).getByRole("textbox", { name: "Amount for line 1" })).toHaveValue("23.85");
    expect(within(dialog).getByRole("textbox", { name: "Amount for line 2" })).toHaveValue("0.00");
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog", { name: "Split" })).toBeNull();
    expect(holder.push).not.toHaveBeenCalled();
    cleanup();

    setup(() => undefined, { wide: false });
    await user.click(await screen.findByRole("button", { name: /Split transaction/ }));
    expect(holder.push).toHaveBeenCalledWith("/transaction/split/?id=txn-chipotle");
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("a split row lists its lines, and Edit split opens them", async () => {
    setup(() => undefined, { id: "txn-target" });
    const user = userEvent.setup();
    const lines = await screen.findByRole("list", { name: "Split across categories" });
    await waitFor(() => expect(within(lines).getAllByRole("listitem").map((li) => li.textContent)).toEqual(["Household$38.20", "Kids & school$25.99"]));
    await user.click(screen.getByRole("button", { name: "Edit split" }));
    const dialog = await screen.findByRole("dialog", { name: "Split" });
    expect(within(dialog).getByRole("status")).toHaveTextContent("Fully allocated");
    expect(within(dialog).getByRole("button", { name: "Remove split" })).toBeInTheDocument();
  });
});

describe("Pay from savings", () => {
  beforeEach(() => vi.useRealTimers());
  const costco = byId("txn-costco");
  const trip = goals.find((g) => g.id === "goal-trip")!;
  const paidRow = (goal: { id: string; name: string }) => ({
    ...costco,
    excluded: true,
    paidFromGoal: { goalId: goal.id, goalName: goal.name, entryId: "entry-paid", amountCents: costco.amountCents },
  });
  const withGoals = (script: Script): Script => (m, path, body) => script(m, path, body) ?? (m === "GET" && path === "/v1/goals" ? { status: 200, body: goals } : undefined);

  it("a goal that had reached its target asks Keep or Take out; Keep says it's paid, with Undo", async () => {
    const { requests } = setup(
      withGoals((m, path) =>
        m === "POST" && path === "/v1/transactions/txn-costco/paid-from-goal"
          ? { status: 200, body: { transaction: paidRow(trip), goal: { ...trip, savedCents: 278737 } } }
          : undefined,
      ),
      { id: "txn-costco" },
    );
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: /^Pay from savings/ }));
    const picker = await screen.findByRole("dialog", { name: "Pay from savings" });
    expect(within(picker).getByText("$1,700 saved")).toBeInTheDocument();
    expect(within(picker).getByText("$3,000 saved")).toBeInTheDocument();
    await user.click(within(picker).getByRole("radio", { name: /Summer trip/ }));
    expect(requests.find((r) => r.method === "POST" && r.path === "/v1/transactions/txn-costco/paid-from-goal")?.body).toEqual({ goalId: "goal-trip" });
    const left = await screen.findByRole("dialog", { name: "$2,787.37 left in Summer trip" });
    await user.click(within(left).getByRole("button", { name: "Keep $2,787.37 in Summer trip" }));
    expect(await screen.findByText("Paid from Summer trip. Left out of budgets.", { selector: "[role=status] *" })).toBeInTheDocument();
    expect(screen.getByRole("group", { name: "Paid from Summer trip, $212.63 from savings, left out of budgets" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Remove payment from Summer trip" })).toBeEnabled();
  });

  it("paying shows at once (Saving…) and goes back with the save error", async () => {
    const reply = deferred();
    setup(withGoals((m, path) => (m === "POST" && path === "/v1/transactions/txn-costco/paid-from-goal" ? reply.promise : undefined)), { id: "txn-costco" });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: /^Pay from savings/ }));
    await user.click(within(await screen.findByRole("dialog", { name: "Pay from savings" })).getByRole("radio", { name: /Couch/ }));
    const remove = await screen.findByRole("button", { name: "Remove payment from Couch" });
    expect(remove).toBeDisabled();
    expect(remove).toHaveTextContent("Saving…");
    reply.resolve({ status: 500, body: { code: "internal", message: "Boom", field: null } });
    expect(await screen.findByRole("button", { name: /^Pay from savings/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Remove payment from Couch" })).not.toBeInTheDocument();
  });
});
