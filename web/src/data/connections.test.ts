import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { createElement, type ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import fixture from "../../test/fixtures/connections.json";
import type { Api } from "@/api/client";
import { setupKeys } from "./transactions";
import { useConnections, useSavePlan529, useUpdateAccount, type Account, type Connection, type Plan529 } from "./connections";

/**
 * 529 plan saves (projection.md §7.2): optimistic, one in flight per account, only the newest queued one sent next, a
 * failure rolls back to the last confirmed plan unless a newer save is pending, and a refresh never overwrites a newer
 * save. Every request carries the full plan.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

type Res = { data?: unknown; error?: unknown; response: Response };
const ok = (data: unknown): Res => ({ data, response: new Response(null, { status: 200 }) });
const fail = (): Res => ({ error: { code: "internal", message: "boom", field: null }, response: new Response(null, { status: 500 }) });
type Call = { method: string; path: string; init: { body?: unknown } };

/** Each PATCH waits for the test to answer it (in order); GETs answer with [list]. */
function fakeApi(list: () => Connection[]) {
  const calls: Call[] = [];
  const waiting: ((r: Res) => void)[] = [];
  const method = (name: string) => (path: string, init: Call["init"] = {}) => {
    calls.push({ method: name, path, init });
    if (name === "GET") return Promise.resolve(ok(structuredClone(list())));
    return new Promise<Res>((resolve) => waiting.push(resolve));
  };
  const api = { GET: method("GET"), POST: method("POST"), PUT: method("PUT"), PATCH: method("PATCH"), DELETE: method("DELETE") } as unknown as Api;
  return { api, calls, patches: () => calls.filter((c) => c.method === "PATCH"), answer: (r: Res) => waiting.shift()!(r), waiting: () => waiting.length };
}

const ID = "acc-529";
const base: Plan529 = { growthBp: 600, monthlyContributionCents: 25000, drawStartMonth: "2031-08", drawYears: 4 };
const account529 = (plan: Plan529 | null): Account => ({
  ...(structuredClone(fixture[1]!.accounts[0]!) as unknown as Account),
  id: ID,
  name: "Kids 529",
  mask: "5521",
  type: "investment",
  subtype: "529",
  plan529: plan,
});
const conns = (plan: Plan529 | null): Connection[] => [{ ...(structuredClone(fixture[1]!) as unknown as Connection), accounts: [account529(plan)] }];

function setup(initial: Plan529 | null = base) {
  let server = conns(initial);
  const fake = fakeApi(() => server);
  holder.api = fake.api;
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  qc.setQueryData(setupKeys.connections, conns(initial));
  const wrapper = ({ children }: { children: ReactNode }) => createElement(QueryClientProvider, { client: qc }, children);
  const { result } = renderHook(() => ({ save: useSavePlan529(), list: useConnections(), update: useUpdateAccount() }), { wrapper });
  const shown = () => qc.getQueryData<Connection[]>(setupKeys.connections)![0]!.accounts[0]!.plan529;
  const answerWith = (plan: Plan529 | null) => act(async () => fake.answer(ok(account529(plan))));
  const answerFail = () => act(async () => fake.answer(fail()));
  const setServer = (plan: Plan529 | null) => (server = conns(plan));
  return { ...fake, qc, result, shown, answerWith, answerFail, setServer };
}

const tick = () => act(async () => void (await Promise.resolve()));

describe("useSavePlan529", () => {
  it("shows the plan at once and sends the full plan", async () => {
    const t = setup(null);
    const first = { ...base, drawStartMonth: "2036-08", monthlyContributionCents: 0 };
    let done: Promise<unknown>;
    act(() => void (done = t.result.current.save(ID, first)));
    expect(t.shown()).toEqual(first);
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    expect(t.patches()[0]!.init.body).toEqual({ plan529: first });
    await t.answerWith(first);
    await expect(done!).resolves.toBeNull();
    expect(t.shown()).toEqual(first);
  });

  it("two rapid saves, the first failing: ends on the second with no rollback", async () => {
    const t = setup();
    const a = { ...base, drawYears: 5 };
    const b = { ...base, drawYears: 6 };
    let ra: Promise<unknown>, rb: Promise<unknown>;
    act(() => void (ra = t.result.current.save(ID, a)));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    act(() => void (rb = t.result.current.save(ID, b)));
    expect(t.shown()).toEqual(b);
    await t.answerFail();
    // The failure didn't flash the old plan back: the newer save is still pending.
    expect(t.shown()).toEqual(b);
    await waitFor(() => expect(t.patches()).toHaveLength(2));
    expect(t.patches().map((c) => c.init.body)).toEqual([{ plan529: a }, { plan529: b }]);
    await t.answerWith(b);
    await expect(ra!).resolves.toBeNull();
    await expect(rb!).resolves.toBeNull();
    expect(t.shown()).toEqual(b);
  });

  it("the second failing after the first succeeded rolls back to the first and says why", async () => {
    const t = setup();
    const a = { ...base, growthBp: 650 };
    const b = { ...base, growthBp: 700 };
    let rb: Promise<{ message: string } | null>;
    act(() => void t.result.current.save(ID, a));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    act(() => void (rb = t.result.current.save(ID, b)));
    await t.answerWith(a);
    expect(t.shown()).toEqual(b);
    await waitFor(() => expect(t.patches()).toHaveLength(2));
    await t.answerFail();
    expect((await rb!)?.message).toBeTruthy();
    expect(t.shown()).toEqual(a);
  });

  it("both failing roll back to the original", async () => {
    const t = setup();
    let rb: Promise<unknown>;
    act(() => void t.result.current.save(ID, { ...base, drawYears: 2 }));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    act(() => void (rb = t.result.current.save(ID, { ...base, drawYears: 3 })));
    await t.answerFail();
    await waitFor(() => expect(t.patches()).toHaveLength(2));
    await t.answerFail();
    await expect(rb!).resolves.not.toBeNull();
    expect(t.shown()).toEqual(base);
  });

  it("edits made while one is in flight replace the queued save: only the newest is sent next", async () => {
    const t = setup();
    act(() => void t.result.current.save(ID, { ...base, drawYears: 2 }));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    act(() => {
      void t.result.current.save(ID, { ...base, drawYears: 3 });
      void t.result.current.save(ID, { ...base, drawYears: 7 });
    });
    await t.answerWith({ ...base, drawYears: 2 });
    await waitFor(() => expect(t.patches()).toHaveLength(2));
    await t.answerWith({ ...base, drawYears: 7 });
    await tick();
    expect(t.patches().map((c) => (c.init.body as { plan529: Plan529 }).plan529.drawYears)).toEqual([2, 7]);
    expect(t.shown()?.drawYears).toBe(7);
  });

  it("a refresh landing while a save is pending keeps the newer plan", async () => {
    const t = setup();
    const newer = { ...base, monthlyContributionCents: 50000 };
    act(() => void t.result.current.save(ID, newer));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    // The server still has the old plan.
    await act(async () => void (await t.result.current.list.refetch()));
    expect(t.shown()).toEqual(newer);
    await t.answerWith(newer);
    t.setServer(newer);
    await act(async () => void (await t.result.current.list.refetch()));
    expect(t.shown()).toEqual(newer);
  });

  it("clearing sends clearPlan529", async () => {
    const t = setup();
    act(() => void t.result.current.save(ID, null));
    expect(t.shown()).toBeNull();
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    expect(t.patches()[0]!.init.body).toEqual({ clearPlan529: true });
    await t.answerWith(null);
  });
});

describe("useSavePlan529 with a change", () => {
  it("builds on what's on screen (a save still on its way), and sends nothing when nothing changes", async () => {
    const t = setup();
    const step = (p: Plan529 | null) => (p ? { ...p, drawYears: p.drawYears + 1 } : p);
    act(() => void t.result.current.save(ID, step));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    act(() => void t.result.current.save(ID, (p) => (p ? { ...p, growthBp: 650 } : p)));
    expect(t.shown()).toEqual({ ...base, drawYears: 5, growthBp: 650 });
    await t.answerWith({ ...base, drawYears: 5 });
    await waitFor(() => expect(t.patches()).toHaveLength(2));
    expect(t.patches()[1]!.init.body).toEqual({ plan529: { ...base, drawYears: 5, growthBp: 650 } });
    await t.answerWith({ ...base, drawYears: 5, growthBp: 650 });
    await act(async () => void (await t.result.current.save(ID, (p) => (p ? { ...p, growthBp: 650 } : p))));
    expect(t.patches()).toHaveLength(2);
  });
});

describe("a switch save racing a plan save", () => {
  it("the switch's answer (with the server's older plan) doesn't replace the pending plan", async () => {
    const t = setup();
    act(() => t.result.current.update.mutate({ id: ID, update: { inOverview: false } }));
    await waitFor(() => expect(t.patches()).toHaveLength(1));
    const newer = { ...base, drawYears: 6 };
    act(() => void t.result.current.save(ID, newer));
    // The switch lands first, still carrying the old plan; its refetch (counted changed) brings the old plan too.
    t.setServer(base)[0]!.accounts[0]!.inOverview = false;
    await act(async () => t.answer(ok({ ...account529(base), inOverview: false })));
    await waitFor(() => expect(t.calls.filter((c) => c.method === "GET" && c.path === "/v1/connections").length).toBeGreaterThan(0));
    await tick();
    const a = t.qc.getQueryData<Connection[]>(setupKeys.connections)![0]!.accounts[0]!;
    expect(a.inOverview).toBe(false);
    expect(a.plan529).toEqual(newer);
    await waitFor(() => expect(t.patches()).toHaveLength(2));
    expect(t.patches()[1]!.init.body).toEqual({ plan529: newer });
    await t.answerWith(newer);
    expect(t.shown()).toEqual(newer);
  });
});
