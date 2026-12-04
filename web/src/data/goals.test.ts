import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { createElement, type ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import entriesFixture from "../../test/fixtures/goal-entries.json";
import goalsFixture from "../../test/fixtures/goals.json";
import type { Api } from "@/api/client";
import { goalKeys, GoalWriter, useGoalEntries, type EntryPages, type Goal, type GoalEntry } from "./goals";
import { txKeys } from "./txnCache";

/**
 * GoalWriter against a real QueryClient and a scripted Api: a removed history line comes back where it was, restored
 * and added lines land in date order once, a removed "Paid" line refreshes budgets and transactions, and the ledger
 * pages by the server's cursor.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

type Res = { data?: unknown; error?: unknown; response: Response };
const ok = (data: unknown, status = 200): Res => ({ data, response: new Response(null, { status }) });
const fail = (status = 500): Res => ({ error: { code: "internal", message: "boom", field: null }, response: new Response(null, { status }) });
type Call = { method: string; path: string; init: { body?: unknown; params?: { path?: Record<string, string>; query?: Record<string, unknown> } } };

function fakeApi(answer: (c: Call) => Res | Promise<Res>) {
  const calls: Call[] = [];
  const method = (name: string) => (path: string, init: Call["init"] = {}) => {
    const c = { method: name, path, init };
    calls.push(c);
    return Promise.resolve(answer(c));
  };
  return { api: { GET: method("GET"), POST: method("POST"), PUT: method("PUT"), PATCH: method("PATCH"), DELETE: method("DELETE") } as unknown as Api, calls };
}

const goals = goalsFixture as unknown as Goal[];
const couch = goals.find((g) => g.id === "goal-couch")!;
const ledger = (entriesFixture as unknown as Record<string, { items: GoalEntry[] }>)["goal-couch"]!.items;

function seeded() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  qc.setQueryData(goalKeys.all, structuredClone(goals));
  qc.setQueryData<EntryPages>(goalKeys.entries("goal-couch"), { pages: [{ items: structuredClone(ledger), nextCursor: null }], pageParams: [null] });
  const ids = () => qc.getQueryData<EntryPages>(goalKeys.entries("goal-couch"))!.pages.flatMap((p) => p.items.map((e) => e.id));
  return { qc, ids };
}

const entry = (over: Partial<GoalEntry>): GoalEntry => ({
  id: "e-new",
  goalId: "goal-couch",
  kind: "one_time",
  amountCents: 5_000,
  onDate: "2026-11-28",
  transactionId: null,
  note: null,
  createdAt: "2026-11-28T15:00:00Z",
  fromPaycheck: false,
  ...over,
});

describe("GoalWriter", () => {
  it("removeEntry leaves at once and comes back at its original index when the server says no", async () => {
    const { qc, ids } = seeded();
    const before = ids();
    const middle = ledger[3]!;
    let answer!: (r: Res) => void;
    const { api } = fakeApi(() => new Promise<Res>((res) => (answer = res)));
    const pending = new GoalWriter(api, qc).removeEntry("goal-couch", middle);
    await waitFor(() => expect(ids()).not.toContain(middle.id));
    answer(fail());
    const r = await pending;
    expect(r.ok).toBe(false);
    expect(ids()).toEqual(before);
  });

  it("restoreEntry puts the line back in date order, once", async () => {
    const { qc, ids } = seeded();
    const line = ledger[3]!;
    qc.setQueryData<EntryPages>(goalKeys.entries("goal-couch"), (p) => ({ ...p!, pages: [{ items: p!.pages[0]!.items.filter((e) => e.id !== line.id), nextCursor: null }] }));
    const { api } = fakeApi(() => ok({ entry: line, goal: couch }));
    const w = new GoalWriter(api, qc);
    await w.restoreEntry("goal-couch", line);
    expect(ids()).toEqual(ledger.map((e) => e.id));
    await w.restoreEntry("goal-couch", line);
    expect(ids().filter((id) => id === line.id)).toHaveLength(1);
  });

  it("insertion order: same day goes by when it was made, newest first", async () => {
    const { qc, ids } = seeded();
    const sameDayOlder = entry({ id: "e-older", onDate: ledger[0]!.onDate, createdAt: "2000-01-01T00:00:00Z" });
    const { api } = fakeApi((c) => ok({ entry: c.path.endsWith("restore") ? sameDayOlder : entry({}), goal: couch }));
    const w = new GoalWriter(api, qc);
    await w.restoreEntry("goal-couch", sameDayOlder);
    expect(ids().indexOf("e-older")).toBe(1);
    await w.addEntry("goal-couch", "one_time", 5_000, "");
    expect(ids()[0]).toBe("e-new");
  });

  it("addEntry sends the amount and a trimmed note, then takes the server's goal and line", async () => {
    const { qc, ids } = seeded();
    const after = { ...couch, savedCents: 175_000 };
    const { api, calls } = fakeApi(() => ok({ entry: entry({ note: "Bonus" }), goal: after }, 201));
    const r = await new GoalWriter(api, qc).addEntry("goal-couch", "one_time", 5_000, "  Bonus  ");
    expect(r.ok && r.value.id).toBe("e-new");
    expect(calls[0]).toMatchObject({ method: "POST", path: "/v1/goals/{id}/entries", init: { params: { path: { id: "goal-couch" } }, body: { kind: "one_time", amountCents: 5_000, note: "Bonus" } } });
    expect(qc.getQueryData<Goal[]>(goalKeys.all)!.find((g) => g.id === "goal-couch")!.savedCents).toBe(175_000);
    expect(ids()[0]).toBe("e-new");
  });

  it("a failed addEntry leaves the goal and its history as they were", async () => {
    const { qc, ids } = seeded();
    const { api } = fakeApi(() => fail());
    const r = await new GoalWriter(api, qc).addEntry("goal-couch", "withdrawal", 5_000, "");
    expect(r.ok).toBe(false);
    expect(ids()).toEqual(ledger.map((e) => e.id));
    expect(qc.getQueryData<Goal[]>(goalKeys.all)).toEqual(goals);
  });

  it("removing a Paid line refreshes budgets and transactions; an ordinary line doesn't", async () => {
    const { qc } = seeded();
    const spy = vi.spyOn(qc, "invalidateQueries");
    const { api } = fakeApi(() => ok(couch));
    const w = new GoalWriter(api, qc);
    const keys = () => spy.mock.calls.map((c) => JSON.stringify(c[0]?.queryKey));
    await w.removeEntry("goal-couch", ledger[0]!);
    expect(keys()).not.toContain(JSON.stringify(["budgets"]));
    spy.mockClear();
    await w.removeEntry("goal-couch", entry({ id: "e-paid", kind: "paid", amountCents: -21_263, transactionId: "txn-costco" }));
    expect(keys()).toEqual(expect.arrayContaining([JSON.stringify(["budgets"]), JSON.stringify(txKeys.all), JSON.stringify(["transaction"])]));
  });
});

describe("useGoalEntries", () => {
  it("pages by the server's cursor until there's none", async () => {
    const { api, calls } = fakeApi((c) =>
      c.init.params?.query?.cursor === "c2"
        ? ok({ items: ledger.slice(2), nextCursor: null })
        : ok({ items: ledger.slice(0, 2), nextCursor: "c2" }),
    );
    holder.api = api;
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const wrapper = ({ children }: { children: ReactNode }) => createElement(QueryClientProvider, { client: qc }, children);
    const { result } = renderHook(() => useGoalEntries("goal-couch"), { wrapper });
    await waitFor(() => expect(result.current.data?.pages).toHaveLength(1));
    expect(result.current.hasNextPage).toBe(true);
    expect(calls[0]!.init.params?.query).toEqual({ limit: 50 });
    await act(() => result.current.fetchNextPage());
    await waitFor(() => expect(result.current.data?.pages).toHaveLength(2));
    expect(calls[1]!.init.params?.query).toEqual({ limit: 50, cursor: "c2" });
    expect(result.current.data!.pages.flatMap((p) => p.items.map((e) => e.id))).toEqual(ledger.map((e) => e.id));
    expect(result.current.hasNextPage).toBe(false);
  });
});
