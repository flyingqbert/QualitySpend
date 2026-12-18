import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook } from "@testing-library/react";
import { createElement, type ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import golden from "../../test/golden/retirement.json";
import goldenLinked from "../../test/golden/retirement-linked.json";
import type { Api } from "@/api/client";
import {
  mergeOverrides,
  NO_OVERRIDES,
  PREVIEW_DEBOUNCE_MS,
  previewBodyFor,
  retirementKeys,
  RetirementWriter,
  useRetirementPreview,
  withOverrides,
  type RetirementPlan,
  type RetirementPreviewBody,
} from "./retirement";

/**
 * Retirement's data layer: the preview request is only what differs from the saved plan; previews wait for a drag to
 * settle and a late answer to an older request never replaces the newer one; edits show at once, go back when the
 * server says no (unless a newer edit owns the field), and drop out once the plan has them.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

type Res = { data?: unknown; error?: unknown; response: Response };
const ok = (data: unknown, status = 200): Res => ({ data, response: new Response(null, { status }) });
const fail = (status = 500): Res => ({ error: { code: "internal", message: "boom", field: null }, response: new Response(null, { status }) });
type Call = { method: string; path: string; init: { body?: unknown } };

function fakeApi(answer: (c: Call) => Res | Promise<Res>) {
  const calls: Call[] = [];
  const method = (name: string) => (path: string, init: Call["init"] = {}) => {
    const c = { method: name, path, init };
    calls.push(c);
    return Promise.resolve(answer(c));
  };
  return { api: { GET: method("GET"), POST: method("POST"), PUT: method("PUT"), PATCH: method("PATCH"), DELETE: method("DELETE") } as unknown as Api, calls };
}

const plan = () => structuredClone(golden.plans.find((p) => p.name === "Matt + Kelly")!.retirement) as unknown as RetirementPlan;
const client = () => new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
const wrapper = (qc: QueryClient) =>
  function W({ children }: { children: ReactNode }) {
    return createElement(QueryClientProvider, { client: qc }, children);
  };
/** Lets timers, promises and React settle (fake timers). */
const flush = (ms = 0) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)));

afterEach(() => {
  vi.useRealTimers();
});

describe("previewBodyFor", () => {
  it("is null when nothing differs, and drops fields equal to what's saved", () => {
    const p = plan();
    expect(previewBodyFor(p, NO_OVERRIDES)).toBeNull();
    expect(previewBodyFor(p, { settings: { roiBeforeBp: 700 }, people: { "person-matt": { retirementYears: 40 } } })).toBeNull();
    expect(previewBodyFor(p, { settings: { roiBeforeBp: 750, roiAfterBp: 500 }, people: { "person-kelly": { retirementYears: 35, withdrawalAge: 60 } } })).toEqual({
      settings: { roiBeforeBp: 750 },
      people: [{ id: "person-kelly", retirementYears: 35 }],
    });
  });

  it("keeps a fixed field order, so the same change is the same query key", () => {
    const p = plan();
    const a = previewBodyFor(p, { settings: { taxRateBp: 2500, roiAfterBp: 550 }, people: {} });
    const b = previewBodyFor(p, { settings: { roiAfterBp: 550, taxRateBp: 2500 }, people: {} });
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
  });

  it("withOverrides shows the answers but keeps the server's projection", () => {
    const p = plan();
    const shown = withOverrides(p, mergeOverrides({ settings: { roiBeforeBp: 800 }, people: {} }, { settings: {}, people: { "person-matt": { name: "Matthew" } } }));
    expect(shown.settings.roiBeforeBp).toBe(800);
    expect(shown.people[0]!.name).toBe("Matthew");
    expect(shown.projection).toBe(p.projection);
  });
});

describe("useRetirementPreview", () => {
  const body = (bp: number): RetirementPreviewBody => ({ settings: { roiBeforeBp: bp }, people: [] });

  it("waits for a drag to settle: one request for the last value", async () => {
    vi.useFakeTimers();
    const { api, calls } = fakeApi(() => ok(plan()));
    holder.api = api;
    const qc = client();
    const { rerender } = renderHook(({ b }) => useRetirementPreview(b), { wrapper: wrapper(qc), initialProps: { b: body(710) } });
    await flush(PREVIEW_DEBOUNCE_MS - 50);
    rerender({ b: body(720) });
    await flush(PREVIEW_DEBOUNCE_MS - 50);
    rerender({ b: body(730) });
    await flush(PREVIEW_DEBOUNCE_MS - 50);
    expect(calls).toHaveLength(0);
    await flush(60);
    expect(calls.map((c) => c.init.body)).toEqual([body(730)]);
  });

  it("asks at once when told to (a slider let go)", async () => {
    vi.useFakeTimers();
    const { api, calls } = fakeApi(() => ok(plan()));
    holder.api = api;
    renderHook(() => useRetirementPreview(body(760), { immediate: true }), { wrapper: wrapper(client()) });
    await flush();
    expect(calls).toHaveLength(1);
  });

  it("a late answer to an older request never replaces the newer one", async () => {
    vi.useFakeTimers();
    const answers: Record<number, (r: Res) => void> = {};
    const { api } = fakeApi((c) => new Promise<Res>((res) => (answers[(c.init.body as RetirementPreviewBody).settings!.roiBeforeBp!] = res)));
    holder.api = api;
    const old = { ...plan(), settings: { ...plan().settings, roiBeforeBp: 750 } };
    const fresh = { ...plan(), settings: { ...plan().settings, roiBeforeBp: 800 } };
    const { result, rerender } = renderHook(({ b }) => useRetirementPreview(b, { immediate: true }), { wrapper: wrapper(client()), initialProps: { b: body(750) } });
    await flush();
    rerender({ b: body(800) });
    await flush();
    answers[800]!(ok(fresh));
    await flush();
    expect(result.current.data?.settings.roiBeforeBp).toBe(800);
    answers[750]!(ok(old));
    await flush();
    expect(result.current.data?.settings.roiBeforeBp).toBe(800);
    expect(result.current.settled).toBe(true);
  });

  it("nothing to preview: no request and no figures", async () => {
    vi.useFakeTimers();
    const { api, calls } = fakeApi(() => ok(plan()));
    holder.api = api;
    const { result } = renderHook(() => useRetirementPreview(null, { immediate: true }), { wrapper: wrapper(client()) });
    await flush(500);
    expect(calls).toHaveLength(0);
    expect(result.current.data).toBeNull();
  });
});

describe("RetirementWriter", () => {
  function seeded(answer: (c: Call) => Res | Promise<Res>) {
    const qc = client();
    const saved = plan();
    qc.setQueryData(retirementKeys.plan, saved);
    const fake = fakeApi((c) => (c.method === "GET" ? ok(qc.getQueryData(retirementKeys.plan)) : answer(c)));
    return { qc, saved, writer: new RetirementWriter(fake.api, qc), calls: fake.calls };
  }

  it("shows a settings change at once and takes it back when the save fails", async () => {
    let answer!: (r: Res) => void;
    const { writer } = seeded(() => new Promise<Res>((res) => (answer = res)));
    const pending = writer.updateSettings({ roiBeforeBp: 800 });
    expect(writer.getPending().settings).toEqual({ roiBeforeBp: 800 });
    await vi.waitFor(() => expect(answer).toBeTypeOf("function"));
    answer(fail());
    const r = await pending;
    expect(r.ok).toBe(false);
    expect(writer.getPending().settings).toEqual({});
  });

  it("a failed save doesn't take back a newer edit of the same field", async () => {
    const answers: ((r: Res) => void)[] = [];
    const { writer } = seeded(() => new Promise<Res>((res) => answers.push(res)));
    const first = writer.updatePerson("person-kelly", { retirementYears: 35 });
    const second = writer.updatePerson("person-kelly", { retirementYears: 30 });
    await vi.waitFor(() => expect(answers).toHaveLength(1));
    answers[0]!(fail());
    await first;
    expect(writer.getPending().people["person-kelly"]).toEqual({ retirementYears: 30 });
    await vi.waitFor(() => expect(answers).toHaveLength(2));
    answers[1]!(fail());
    await second;
    expect(writer.getPending().people["person-kelly"]).toBeUndefined();
  });

  it("writes go out one at a time, in order", async () => {
    const answers: ((r: Res) => void)[] = [];
    const { writer, calls } = seeded(() => new Promise<Res>((res) => answers.push(res)));
    void writer.updateSettings({ roiBeforeBp: 750 });
    void writer.updateSettings({ roiBeforeBp: 800 });
    await vi.waitFor(() => expect(answers).toHaveLength(1));
    expect(calls.filter((c) => c.method === "PATCH")).toHaveLength(1);
    answers[0]!(ok({}));
    await vi.waitFor(() => expect(answers).toHaveLength(2));
    expect(calls.filter((c) => c.method === "PATCH").map((c) => c.init.body)).toEqual([{ roiBeforeBp: 750 }, { roiBeforeBp: 800 }]);
  });

  it("once the plan has a save, it drops out of the overrides", async () => {
    const { qc, writer, saved } = seeded((c) => {
      qc.setQueryData(retirementKeys.plan, { ...saved, settings: { ...saved.settings, ...(c.init.body as object) } });
      return ok({});
    });
    await writer.updateSettings({ taxRateBp: 2500 });
    await vi.waitFor(() => expect(writer.getPending()).toEqual(NO_OVERRIDES));
    expect(qc.getQueryData<RetirementPlan>(retirementKeys.plan)!.settings.taxRateBp).toBe(2500);
  });
});

describe("RetirementWriter links (design/retirement-balances)", () => {
  const linkedGolden = (name: string) => structuredClone(goldenLinked.plans.find((p) => p.name === name)!.retirement) as unknown as RetirementPlan;
  const IRA = "acc-vanguard-ira";
  const K401 = "acc-fidelity-401k";

  function seeded(start: RetirementPlan, answer: (c: Call) => Res | Promise<Res>) {
    const qc = client();
    qc.setQueryData(retirementKeys.plan, start);
    const fake = fakeApi((c) => (c.method === "GET" ? ok(qc.getQueryData(retirementKeys.plan)) : answer(c)));
    return { qc, writer: new RetirementWriter(fake.api, qc), calls: fake.calls };
  }
  const shown = (qc: QueryClient) => qc.getQueryData<RetirementPlan>(retirementKeys.plan)!;

  it("a tick shows at once (worked out like the server), then the server's plan and what changed", async () => {
    const start = linkedGolden("Typed with accounts");
    let answer!: (r: Res) => void;
    const { qc, writer, calls } = seeded(start, () => new Promise<Res>((res) => (answer = res)));
    const pending = writer.link("person-matt", K401);
    await vi.waitFor(() => expect(answer).toBeTypeOf("function"));
    expect(shown(qc).people[0]!.balanceSource).toBe("linked");
    expect(shown(qc).people[0]!.balanceCents).toBe(61_240_012);
    expect(calls.find((c) => c.method === "PUT")!.path).toBe("/v1/retirement/people/{id}/accounts/{accountId}");
    const server = { ...shown(qc), change: { movedFrom: null, releasedPersonId: null } };
    answer(ok(server));
    const r = await pending;
    expect(r).toEqual({ ok: true, value: { movedFrom: null, releasedPersonId: null } });
  });

  it("a failed tick goes back to the plan before it and refetches", async () => {
    const start = linkedGolden("Linked");
    const { qc, writer } = seeded(start, () => ({ error: { code: "account_taken", message: "This account was just linked to Kelly.", field: null }, response: new Response(null, { status: 409 }) }));
    const r = await writer.unlink("person-matt", K401);
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.error.message).toBe("This account was just linked to Kelly.");
    expect(shown(qc).people).toEqual(start.people);
    // Refetched (by whoever shows it): someone else may have the account now.
    await vi.waitFor(() => expect(qc.getQueryState(retirementKeys.plan)!.isInvalidated).toBe(true));
  });

  it("ticks go one at a time: a queued tick waits, then applies on top of the first's answer (A succeeds)", async () => {
    const start = linkedGolden("Typed with accounts");
    const answers: ((r: Res) => void)[] = [];
    const { qc, writer } = seeded(start, () => new Promise<Res>((res) => answers.push(res)));
    const a = writer.link("person-matt", K401);
    await vi.waitFor(() => expect(answers).toHaveLength(1));
    const b = writer.link("person-kelly", IRA);
    // B is queued: not shown yet, and not sent.
    await new Promise((r) => setTimeout(r, 20));
    expect(answers).toHaveLength(1);
    expect(shown(qc).people[1]!.accountIds).toEqual([]);
    const serverA = { ...shown(qc), change: { movedFrom: null, releasedPersonId: null } };
    answers[0]!(ok(serverA));
    await a;
    // B now applies on top of A's answer: both ticks are on screen, nothing flickers off.
    await vi.waitFor(() => expect(answers).toHaveLength(2));
    expect(shown(qc).people[0]!.accountIds).toEqual([K401]);
    expect(shown(qc).people[1]!.accountIds).toEqual([IRA]);
    answers[1]!(ok({ ...shown(qc), change: { movedFrom: null, releasedPersonId: null } }));
    expect((await b).ok).toBe(true);
    expect(shown(qc).people[0]!.accountIds).toEqual([K401]);
    expect(shown(qc).people[1]!.accountIds).toEqual([IRA]);
  });

  it("ticks go one at a time: A fails while B is queued, A's tick goes and B applies on the plan before A", async () => {
    const start = linkedGolden("Typed with accounts");
    const answers: ((r: Res) => void)[] = [];
    const { qc, writer } = seeded(start, () => new Promise<Res>((res) => answers.push(res)));
    const a = writer.link("person-matt", K401);
    await vi.waitFor(() => expect(answers).toHaveLength(1));
    expect(shown(qc).people[0]!.accountIds).toEqual([K401]);
    const b = writer.link("person-kelly", IRA);
    answers[0]!(fail());
    expect((await a).ok).toBe(false);
    await vi.waitFor(() => expect(answers).toHaveLength(2));
    // No phantom tick for A; B's tick is shown.
    expect(shown(qc).people[0]!.accountIds).toEqual([]);
    expect(shown(qc).people[0]!.balanceSource).toBe("typed");
    expect(shown(qc).people[1]!.accountIds).toEqual([IRA]);
    answers[1]!(ok({ ...shown(qc), change: { movedFrom: null, releasedPersonId: null } }));
    expect((await b).ok).toBe(true);
    expect(shown(qc).people[0]!.accountIds).toEqual([]);
    expect(shown(qc).people[1]!.accountIds).toEqual([IRA]);
  });

  it("add a person, then link each tick: a failed link is the notice, the others still go through", async () => {
    const start = linkedGolden("Typed with accounts");
    const kelly = start.people[1]!;
    const matt = { ...start, people: [start.people[0]!] };
    const { qc, writer, calls } = seeded(matt, (c) => {
      if (c.method === "POST") {
        qc.setQueryData(retirementKeys.plan, start);
        return ok(kelly, 201);
      }
      if (c.method === "PUT" && JSON.stringify(c.init).includes(IRA)) return { error: null, response: new Response(null, { status: 503 }) };
      return ok({ ...shown(qc), change: { movedFrom: null, releasedPersonId: null } });
    });
    const draft = { ...kelly } as unknown as Parameters<RetirementWriter["addPerson"]>[0];
    const r = await writer.addPersonAndLink(draft, [IRA, K401]);
    expect(r.ok).toBe(true);
    if (r.ok) expect(r.value.notice).toEqual({ text: "Something went wrong. Try again.", undo: null });
    expect(calls.filter((c) => c.method === "PUT")).toHaveLength(2);
  });
});
