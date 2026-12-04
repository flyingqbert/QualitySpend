import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, describe, expect, it, vi } from "vitest";
import goalsFixture from "../../../test/fixtures/goals.json";
import fixture from "../../../test/fixtures/transactions.json";
import type { Api, ApiPaths } from "@/api/client";
import type { Goal } from "@/data/goals";
import { useTransaction, useTxnWriter } from "@/data/transactions";
import { txKeys, type TxnPages } from "@/data/txnCache";
import { EMPTY_FILTER, type Txn } from "@/data/txnFilter";
import { ToastProvider } from "@/ui";
import { PayFromSavings } from "./PayFromSavings";

/**
 * Pay from savings on its own (the detail's row) over a scripted fetch: Keep says it's paid; Take out marks the goal
 * paid, and a failed Take out says why; Remove puts it back in budgets and its Undo pays again without asking.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | undefined;
const BOOM: Reply = { status: 400, body: { code: "bad_request", message: "That goal is closed.", field: null } };

const costco = (fixture.items as Txn[]).find((t) => t.id === "txn-costco")!;
const goals = goalsFixture as unknown as Goal[];
const trip = goals.find((g) => g.id === "goal-trip")!;
const paidRow = (g: Goal): Txn => ({ ...costco, excluded: true, paidFromGoal: { goalId: g.id, goalName: g.name, entryId: "entry-paid", amountCents: costco.amountCents } });

function Row() {
  const t = useTransaction("txn-costco").data;
  const writer = useTxnWriter();
  return t ? <PayFromSavings t={t} writer={writer} /> : null;
}

function setup(script: Script = () => undefined) {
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
      const reply: Reply =
        script(req.method, path, body) ??
        (req.method === "GET" && path === "/v1/goals"
          ? { status: 200, body: goals }
          : req.method === "PATCH" && path === "/v1/goals/goal-trip"
            ? { status: 200, body: { ...trip, ...(body as object) } }
            : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  qc.setQueryData<TxnPages>(txKeys.list(EMPTY_FILTER), { pages: [{ items: [structuredClone(costco)], nextCursor: null }], pageParams: [null] });
  qc.setQueryData(txKeys.one("txn-costco"), structuredClone(costco));
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <Row />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { requests };
}

const toast = (text: string) => screen.findByText(text, { selector: "[role=status] *" });
const payFrom = async (user: ReturnType<typeof userEvent.setup>, name: RegExp) => {
  await user.click(await screen.findByRole("button", { name: /^Pay from savings/ }));
  await user.click(within(await screen.findByRole("dialog", { name: "Pay from savings" })).getByRole("radio", { name }));
};
const tripPaid: Script = (m, path) =>
  m === "POST" && path === "/v1/transactions/txn-costco/paid-from-goal" ? { status: 200, body: { transaction: paidRow(trip), goal: { ...trip, savedCents: 278_737, kept: true } } } : undefined;

afterEach(() => vi.unstubAllGlobals());

describe("PayFromSavings", () => {
  it("Keep: the goal stays as it is and the toast says it's paid", async () => {
    const { requests } = setup(tripPaid);
    const user = userEvent.setup();
    await payFrom(user, /Summer trip/);
    await user.click(within(await screen.findByRole("dialog", { name: "$2,787.37 left in Summer trip" })).getByRole("button", { name: "Keep $2,787.37 in Summer trip" }));
    expect(await toast("Paid from Summer trip. Left out of budgets.")).toBeInTheDocument();
    expect(requests.some((r) => r.method === "PATCH")).toBe(false);
  });

  it("Take out marks the goal paid; a failed Take out says why", async () => {
    const { requests } = setup((m, path, body) => tripPaid(m, path, body) ?? (m === "PATCH" && path === "/v1/goals/goal-trip" ? BOOM : undefined));
    const user = userEvent.setup();
    await payFrom(user, /Summer trip/);
    await user.click(within(await screen.findByRole("dialog", { name: "$2,787.37 left in Summer trip" })).getByRole("button", { name: "Take $2,787.37 out" }));
    expect(await toast("That goal is closed.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "PATCH")?.body).toEqual({ status: "paid" });
    expect(screen.queryByText("Paid from Summer trip. Left out of budgets.")).not.toBeInTheDocument();
  });

  it("Take out that saves says it's paid", async () => {
    setup(tripPaid);
    const user = userEvent.setup();
    await payFrom(user, /Summer trip/);
    await user.click(within(await screen.findByRole("dialog", { name: "$2,787.37 left in Summer trip" })).getByRole("button", { name: "Take $2,787.37 out" }));
    expect(await toast("Paid from Summer trip. Left out of budgets.")).toBeInTheDocument();
  });

  it("Remove puts it back in budgets; Undo pays from the same goal again, without asking", async () => {
    let paid = false;
    const { requests } = setup((m, path) => {
      if (path !== "/v1/transactions/txn-costco/paid-from-goal") return undefined;
      paid = m === "POST";
      return paid
        ? { status: 200, body: { transaction: paidRow(trip), goal: { ...trip, savedCents: 278_737, kept: true } } }
        : { status: 200, body: { transaction: costco, goal: trip } };
    });
    const user = userEvent.setup();
    await payFrom(user, /Summer trip/);
    await user.click(within(await screen.findByRole("dialog", { name: "$2,787.37 left in Summer trip" })).getByRole("button", { name: "Keep $2,787.37 in Summer trip" }));
    const remove = await screen.findByRole("button", { name: "Remove payment from Summer trip" });
    await user.click(remove);
    expect(await toast("Back in your budget.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Undo" }));
    expect(await toast("Paid from Summer trip. $2,787.37 still in Summer trip.")).toBeInTheDocument();
    // An Undo of a removal never asks Keep / Take out.
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(requests.filter((r) => r.path === "/v1/transactions/txn-costco/paid-from-goal").map((r) => r.method)).toEqual(["POST", "DELETE", "POST"]);
  });
});
