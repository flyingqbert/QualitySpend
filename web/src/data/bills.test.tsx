import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import createClient from "openapi-fetch";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Api, ApiPaths, ApiResult } from "@/api/client";
import { FakeBillsServer, type FakeBillCard, type FakeBillsStart, type FakeReply } from "../../test/fakes/billsServer";
import { accountKeys, useMe, type Me } from "./account";
import { billKeys, useBillCardId, useBillHistory, useBills, useBillsWriter, type BillMonth } from "./bills";
import { swapDataSet } from "./family";

/**
 * The Bills writer and hooks against the typed client over the fake server (test/fakes/billsServer.ts, which follows the
 * real one's rules), with calls held or failed to line up the races of design/bills-setup/plan.md §2.6 and §9.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api, useSession: () => ({}) }));

const NOV = "2026-11";
const DEC = "2026-12";
const JAN = "2027-01";

const card = (id: string, name: string, o: Partial<FakeBillCard> = {}): FakeBillCard => ({
  id, name, kind: "bill", position: 0, labelId: null, labelFrom: null, startMonth: "2026-01", endMonth: null, ...o,
});
/** Phone ($1.00 typed in December) and Rent holdout ($5.00 withheld from November on); TV and Gas are suggested. */
const START: FakeBillsStart = {
  labels: [{ id: "l", name: "Bill: Mobile" }, { id: "k", name: "Kids" }],
  cards: [card("p", "Phone"), card("r", "Rent holdout", { kind: "withholding", position: 1 })],
  entries: [
    { typeId: "p", month: DEC, amountCents: 100, payee: null, typed: true },
    { typeId: "r", month: NOV, amountCents: 500, payee: null, typed: true },
  ],
  hidden: ["electricity", "water", "internet", "trash", "insurance"],
};

type Hook = { on: RegExp; run: (answer: () => FakeReply) => Promise<FakeReply> };
const OFFLINE = "offline" as const;

async function setup(start: FakeBillsStart = START, months: readonly string[] = [DEC]) {
  const server = new FakeBillsServer(start);
  const hooks: Hook[] = [];
  const requests: { call: string; query: URLSearchParams; body: Record<string, unknown> }[] = [];
  const me = { status: 200, seenGuides: [] as string[], userId: "u" };
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const url = new URL(req.url);
      const text = await req.text();
      const body = text ? JSON.parse(text) : {};
      const call = `${req.method} ${url.pathname}`;
      requests.push({ call, query: url.searchParams, body });
      const answer = (): FakeReply => {
        if (call === "GET /v1/me") return { status: 200, body: { id: me.userId, userId: me.userId, seenGuides: me.seenGuides } };
        if (call === "PUT /v1/me/guides/bills") return me.status === 200 ? { status: 204, body: null } : { status: me.status, body: { code: "internal", message: "boom", field: null } };
        return server.handle(req.method, url.pathname + url.search, body) ?? { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      };
      const i = hooks.findIndex((h) => h.on.test(call));
      const reply = i < 0 ? answer() : await hooks.splice(i, 1)[0]!.run(answer);
      return new Response(reply.body === null ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json", ...(reply.body === null ? { "content-length": "0" } : {}) } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const wrapper = ({ children }: { children: ReactNode }) => <QueryClientProvider client={qc}>{children}</QueryClientProvider>;
  const view = renderHook(() => ({ writer: useBillsWriter(), months: [useBills(months[0]!), useBills(months[1] ?? months[0]!), useBills(months[2] ?? months[0]!)] }), { wrapper });
  const { writer } = view.result.current;
  const month = (m: string) => qc.getQueryData<BillMonth>(billKeys.month(m))!;
  await waitFor(() => months.forEach((m) => expect(month(m)).toBeDefined()));
  requests.length = 0;

  const env = {
    server, requests, qc, wrapper, writer, month, me, unmount: view.unmount,
    names: (m: string) => month(m).cards.map((c) => c.name),
    ids: (m: string) => month(m).cards.map((c) => c.typeId),
    keys: (m: string) => month(m).suggestions.map((s) => s.key),
    count: (call: string) => requests.filter((r) => r.call === call).length,
    gets: (m: string) => requests.filter((r) => r.call === `GET /v1/bills/${m}`).length,
    bodies: (call: string) => requests.filter((r) => r.call === call).map((r) => r.body),
    /** Holds the next such call. The server answers it when it arrives ("answered": only the answer is late), once released, or never (a failure). */
    hold(on: RegExp, when: "answered" | "unsent" | FakeReply | typeof OFFLINE = "unsent") {
      let release = () => {};
      const gate = new Promise<void>((resolve) => (release = resolve));
      hooks.push({
        on,
        run: async (answer) => {
          const early = when === "answered" ? answer() : null;
          await gate;
          if (when === OFFLINE) throw new TypeError("Failed to fetch");
          return typeof when === "object" ? when : (early ?? answer());
        },
      });
      return () => act(async () => { release(); await idle(); });
    },
    /** The next such call fails. [lost]: the server did it, but the answer never came. */
    fail(on: RegExp, how: FakeReply | typeof OFFLINE, lost = false) {
      hooks.push({
        on,
        run: async (answer) => {
          if (lost) answer();
          if (how === OFFLINE) throw new TypeError("Failed to fetch");
          return how;
        },
      });
    },
    suggested: (m = DEC) => writer.newCard({ month: m, kind: "bill", name: "TV", suggestionKey: "tv" }),
    signOut: () => act(async () => { void qc.cancelQueries(); qc.clear(); await idle(); }),
  };
  return env;
}

const idle = async () => {
  for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r, 0));
};
/** Lets everything that isn't held finish. */
const settle = () => act(idle);
const TYPES = /^POST \/v1\/bills\/2026-12\/types$/;
const ADD = "POST /v1/bills/2026-12/types";
const BOOM: FakeReply = { status: 500, body: { code: "internal", message: "boom", field: null } };
const error = (r: ApiResult<unknown>) => (r.ok ? null : r.error);
const value = <T,>(r: ApiResult<T>): T => {
  if (!r.ok) throw new Error(r.error.message);
  return r.value;
};
/** What [p] resolved to so far. */
const peek = <T,>(p: Promise<T>) => {
  const seen = { done: false };
  void p.then(() => (seen.done = true));
  return seen;
};

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-12-20T12:00:00"));
});
afterEach(() => vi.useRealTimers());

describe("adding a suggestion", () => {
  it("shows at once, survives a refetch with and without the saved card, then the months refetch once", async () => {
    const e = await setup(START, [NOV, DEC, JAN]);
    const release = e.hold(TYPES, "answered");
    const answered = e.hold(/GET \/v1\/bills\/2026-12$/, "unsent");
    const card = e.suggested();
    const adding = e.writer.add(card);
    await settle();
    for (const m of [DEC, JAN]) {
      expect(e.names(m)).toEqual(["Phone", "TV", "Rent holdout"]);
      expect(e.ids(m)[1]).toBe(card.pendingId);
      expect(e.keys(m)).toEqual(["gas"]);
    }
    expect(e.names(NOV)).toEqual(["Phone", "Rent holdout"]);
    expect(e.month(DEC)).toMatchObject({ billsTotalCents: 100, withholdingTotalCents: 500 });
    expect(e.gets(DEC)).toBe(0);

    // The server has the card, its answer is on the way: a refetch lists it.
    void e.qc.refetchQueries({ queryKey: billKeys.month(DEC), exact: true });
    await settle();
    expect(e.ids(DEC)).toEqual(["p", card.pendingId, "r"]);
    await answered();
    expect(e.ids(DEC)).toEqual(["p", "new-1", "r"]);
    expect(e.keys(DEC)).toEqual(["gas"]);
    expect(e.writer.findCard(e.month(DEC), card.pendingId)?.typeId).toBe("new-1");

    e.requests.length = 0;
    await release();
    expect(value(await adding)).toMatchObject({ typeId: "new-1", result: "new" });
    for (const m of [DEC, JAN]) expect(e.ids(m)).toEqual(["p", "new-1", "r"]);
    expect([NOV, DEC, JAN].map(e.gets)).toEqual([1, 1, 1]);
    expect(e.requests.filter((r) => r.call.startsWith("GET /v1/bills/")).every((r) => r.query.get("today") === "2026-12-20")).toBe(true);
  });

  it("a refetch the server answered before the add can't take the card away: it's put back", async () => {
    const e = await setup();
    const refetch = e.hold(/GET \/v1\/bills\/2026-12$/, "answered");
    void e.qc.refetchQueries({ queryKey: billKeys.month(DEC), exact: true });
    await settle();
    const release = e.hold(TYPES);
    const card = e.suggested();
    const adding = e.writer.add(card);
    await settle();
    // Canceled before the card showed.
    expect(e.qc.getQueryState(billKeys.month(DEC))?.fetchStatus).toBe("idle");
    expect(e.ids(DEC)).toEqual(["p", card.pendingId, "r"]);
    await refetch();
    expect(e.ids(DEC)).toEqual(["p", card.pendingId, "r"]);
    // A window focus during the add.
    void e.qc.refetchQueries({ queryKey: billKeys.month(DEC), exact: true });
    await settle();
    expect(e.ids(DEC)).toEqual(["p", card.pendingId, "r"]);
    expect(e.keys(DEC)).toEqual(["gas"]);
    await release();
    expect((await adding).ok).toBe(true);
    expect(e.ids(DEC)).toEqual(["p", "new-1", "r"]);
  });

  it("a month that loads for the first time during the add has the card too, and isn't stopped", async () => {
    const e = await setup();
    const load = e.hold(/GET \/v1\/bills\/2027-01$/, "answered");
    const january = renderHook(() => useBills(JAN), { wrapper: e.wrapper });
    await settle();
    const release = e.hold(TYPES);
    const card = e.suggested();
    const adding = e.writer.add(card);
    await settle();
    await load();
    expect(e.ids(JAN)).toEqual(["p", card.pendingId, "r"]);
    await release();
    await adding;
    expect(e.ids(JAN)).toEqual(["p", "new-1", "r"]);
    january.unmount();
  });

  it("the saved id is known no later than the month that lists it, also next to a card with the same name", async () => {
    const e = await setup();
    const bill = e.suggested();
    const held = e.writer.newCard({ month: DEC, kind: "withholding", name: "TV set", amountCents: 700 });
    const listed: Record<string, string | null> = {};
    e.qc.getQueryCache().subscribe(() => {
      for (const c of e.month(DEC).cards) {
        if (c.name === "TV") listed[c.typeId] ??= e.writer.savedCardId(bill.pendingId);
        if (c.name === "TV set") listed[c.typeId] ??= e.writer.savedCardId(held.pendingId);
      }
    });
    const ids = renderHook(() => [useBillCardId(bill.pendingId), useBillCardId("p")], { wrapper: e.wrapper });
    expect(ids.result.current).toEqual([bill.pendingId, "p"]);
    await act(async () => {
      await Promise.all([e.writer.add(bill), e.writer.add(held)]);
    });
    expect(listed).toEqual({ [bill.pendingId]: null, "new-1": "new-1", "new-2": "new-2" });
    const real = e.writer.savedCardId(bill.pendingId)!;
    expect(ids.result.current).toEqual([real, "p"]);
    // Either id finds the card, whichever the month has.
    expect(e.writer.findCard(e.month(DEC), bill.pendingId)).toMatchObject({ typeId: real, name: "TV" });
    const pending = { ...e.month(DEC), cards: [{ ...e.month(DEC).cards[1]!, typeId: bill.pendingId }] };
    expect(e.writer.findCard(pending, real)?.typeId).toBe(bill.pendingId);
  });

  it("no answer: sent once more with the same createId, then rolled back; the next tap reuses it until there's a clear answer", async () => {
    const e = await setup();
    e.fail(TYPES, OFFLINE);
    e.fail(TYPES, OFFLINE);
    const card = e.suggested();
    expect(error(await e.writer.add(card))?.kind).toBe("offline");
    await settle();
    expect(e.bodies(ADD).map((b) => b.createId)).toEqual([card.createId, card.createId]);
    expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
    expect(e.keys(DEC)).toEqual(["gas", "tv"]);
    expect(e.gets(DEC)).toBe(1);
    expect(e.suggested()).toEqual(card);
    expect(e.suggested(JAN).createId).not.toBe(card.createId);

    // The server's error isn't a clear answer either, and isn't sent again by itself.
    e.fail(TYPES, BOOM);
    expect(error(await e.writer.add(e.suggested()))?.kind).toBe("server");
    expect(e.count(ADD)).toBe(3);
    expect(e.suggested().createId).toBe(card.createId);

    e.fail(TYPES, { status: 409, body: { code: "duplicate_name", message: "You already have a card called TV.", field: "name" } });
    expect(error(await e.writer.add(e.suggested()))?.message).toBe("You already have a card called TV.");
    expect(e.suggested().createId).not.toBe(card.createId);
    await settle();
  });

  it("an answer that got lost: the retry gets the same card, once", async () => {
    const e = await setup();
    e.fail(TYPES, OFFLINE, true);
    expect(value(await e.writer.add(e.suggested())).typeId).toBe("new-1");
    await settle();
    expect(e.count(ADD)).toBe(2);
    expect(e.names(DEC)).toEqual(["Phone", "TV", "Rent holdout"]);
  });

  it("both answers lost: the refetch shows the saved card, and the next tap finds it", async () => {
    const e = await setup();
    e.fail(TYPES, OFFLINE, true);
    e.fail(TYPES, OFFLINE, true);
    expect((await e.writer.add(e.suggested())).ok).toBe(false);
    await settle();
    expect(e.ids(DEC)).toEqual(["p", "new-1", "r"]);
    expect(value(await e.writer.add(e.suggested())).typeId).toBe("new-1");
    await settle();
  });

  it.each([false, true])("a card whose add got no answer, then removed (its answer lost too: %s), is added again with a new createId", async (removeLost) => {
    const e = await setup();
    const lawn = () => e.writer.newCard({ month: DEC, kind: "bill", name: "Lawn care" });
    e.fail(TYPES, OFFLINE, true);
    e.fail(TYPES, OFFLINE, true);
    const first = lawn();
    expect((await e.writer.add(first)).ok).toBe(false);
    await settle();
    expect(e.ids(DEC)).toEqual(["p", "new-1", "r"]);
    expect(lawn().createId).toBe(first.createId);
    if (removeLost) e.fail(/\/remove$/, OFFLINE, true);
    expect((await e.writer.remove("new-1", DEC)).ok).toBe(!removeLost);
    await settle();
    expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
    // The old one finds the removed card, as on the server: 200, and nothing added.
    const old = e.server.handle("POST", "/v1/bills/2026-12/types", { createId: first.createId, kind: "bill", name: "Lawn care" })!;
    expect([old.status, (old.body as { month: BillMonth }).month.cards.length]).toEqual([200, 2]);
    expect(value(await e.writer.add(lawn())).typeId).toBe("new-2");
    await settle();
    expect(e.bodies(ADD).at(-1)!.createId).not.toBe(first.createId);
    expect(e.ids(DEC)).toEqual(["p", "new-2", "r"]);
  });

  it("a double tap is one add", async () => {
    const e = await setup();
    const release = e.hold(TYPES);
    const adds = [e.writer.add(e.suggested()), e.writer.add(e.suggested())];
    await settle();
    expect(e.names(DEC)).toEqual(["Phone", "TV", "Rent holdout"]);
    await release();
    expect((await Promise.all(adds)).map((r) => value(r).typeId)).toEqual(["new-1", "new-1"]);
    expect(e.count(ADD)).toBe(1);
  });

  it("a name a removed card keeps until later: nothing is drawn twice, and the add rolls back", async () => {
    const e = await setup({ ...START, cards: [...START.cards!, card("old", "tv", { position: 2, endMonth: JAN })] }, [DEC, JAN]);
    const release = e.hold(TYPES);
    const adding = e.writer.add(e.suggested());
    await settle();
    expect(e.names(DEC)).toEqual(["Phone", "tv", "Rent holdout"]);
    expect(e.names(JAN)).toEqual(["Phone", "TV", "Rent holdout"]);
    await release();
    expect(error(await adding)).toMatchObject({ kind: "validation", field: "name", message: "tv is on your bills until January 2027. Add it again from that month on." });
    expect(e.names(JAN)).toEqual(["Phone", "Rent holdout"]);
    expect([DEC, JAN].map(e.gets)).toEqual([1, 1]);
  });
});

it("a typed add shows only once saved", async () => {
  const e = await setup(START, [DEC, JAN]);
  const release = e.hold(TYPES);
  const adding = e.writer.add(e.writer.newCard({ month: DEC, kind: "withholding", name: "Mortgage", amountCents: 900 }));
  await settle();
  expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
  await release();
  await adding;
  expect(e.bodies(ADD)).toEqual([expect.objectContaining({ kind: "withholding", name: "Mortgage", amountCents: 900, suggestionKey: null })]);
  for (const m of [DEC, JAN]) expect(e.names(m)).toEqual(["Phone", "Rent holdout", "Mortgage"]);
  expect(e.month(DEC).withholdingTotalCents).toBe(1400);
});

describe("writes on a card whose add has no answer yet", () => {
  const typeCalls = (e: Awaited<ReturnType<typeof setup>>) => e.requests.map((r) => r.call).filter((c) => c.includes("/v1/bill-types/"));

  it("a label, a name and an amount wait, then go out with the real id", async () => {
    const e = await setup();
    const release = e.hold(TYPES);
    const card = e.suggested();
    // Before the add even starts.
    const label = e.writer.setLabel(card.pendingId, { id: "k", name: "Kids" }, DEC);
    const adding = e.writer.add(card);
    const rename = e.writer.rename(card.pendingId, "Cable", DEC);
    const amount = e.writer.setAmount(card.pendingId, DEC, 4500);
    await settle();
    expect(typeCalls(e)).toEqual([]);
    expect(e.month(DEC).cards[1]).toMatchObject({ typeId: card.pendingId, name: "TV", labelName: "Kids", amountCents: 4500 });
    await release();
    expect((await adding).ok).toBe(true);
    expect(value(await label)).toMatchObject({ typeId: "new-1", labelName: "Kids" });
    expect(value(await rename).name).toBe("Cable");
    expect((await amount).ok).toBe(true);
    await settle();
    expect(typeCalls(e)).toEqual(["PATCH /v1/bill-types/new-1", "PATCH /v1/bill-types/new-1"]);
    expect(e.count("PUT /v1/bills/2026-12/types/new-1")).toBe(1);
    expect(e.month(DEC).cards[1]).toMatchObject({ typeId: "new-1", name: "Cable", labelName: "Kids", amountCents: 4500 });
    // A sheet that still has the old id.
    expect(value(await e.writer.createLabel(card.pendingId, "Bill: Cable", DEC)).labelName).toBe("Bill: Cable");
    await settle();
  });

  it("removing it shows at once, also over a refetch with the saved card, and Undo knows the real one", async () => {
    const e = await setup(START, [DEC, JAN]);
    const release = e.hold(TYPES, "answered");
    const removed = e.hold(/\/remove$/);
    const card = e.suggested();
    const adding = e.writer.add(card);
    const removing = e.writer.remove(card.pendingId, DEC);
    await settle();
    const gone = () => {
      for (const m of [DEC, JAN]) expect(e.names(m)).toEqual(["Phone", "Rent holdout"]);
    };
    gone();
    void e.qc.refetchQueries({ queryKey: billKeys.all });
    await settle();
    gone();
    await release();
    expect((await adding).ok).toBe(true);
    gone();
    await removed();
    const removal = value(await removing);
    expect(removal).toMatchObject({ typeId: "new-1", cardName: "TV", month: DEC, canUndo: true });
    gone();
    expect((await e.writer.undoRemove(removal)).ok).toBe(true);
    for (const m of [DEC, JAN]) expect(e.ids(m)).toEqual(["p", "new-1", "r"]);
    await settle();
  });

  it("fail with the add's error if it fails, and send nothing; the months refetch once", async () => {
    const e = await setup();
    const release = e.hold(TYPES);
    // Someone in the family adds it first.
    e.server.handle("POST", "/v1/bills/2026-12/types", { createId: "theirs", kind: "bill", name: "TV" });
    const pending = e.suggested();
    const adding = e.writer.add(pending);
    const waiting = [e.writer.setLabel(pending.pendingId, { id: "k", name: "Kids" }, DEC), e.writer.remove(pending.pendingId, DEC)];
    await settle();
    await release();
    const says = error(await adding);
    expect(says?.message).toBe("You already have a card called TV.");
    for (const w of waiting) expect(error(await w)).toEqual(says);
    expect(error(await e.writer.rename(pending.pendingId, "Cable", DEC))).toEqual(says);
    await settle();
    expect(typeCalls(e)).toEqual([]);
    expect(e.gets(DEC)).toBe(1);
    expect(e.ids(DEC)).toEqual(["p", "new-1", "r"]);
  });
});

describe("names and labels", () => {
  it("send the month on screen and today, and show in every loaded month; a label shows at once and rolls back", async () => {
    const e = await setup(START, [NOV, DEC]);
    const release = e.hold(/^PATCH/);
    const picking = e.writer.setLabel("p", { id: "l", name: "Bill: Mobile" }, DEC);
    await settle();
    for (const m of [NOV, DEC]) expect(e.month(m).cards[0]!.labelName).toBe("Bill: Mobile");
    await release();
    expect(value(await picking).labelId).toBe("l");
    e.fail(/^PATCH/, { status: 409, body: { code: "label_in_use", message: '"Kids" already fills in TV. Pick another label.', field: null } });
    expect(error(await e.writer.setLabel("p", { id: "k", name: "Kids" }, DEC))).toMatchObject({ kind: "validation", message: '"Kids" already fills in TV. Pick another label.' });
    expect(e.month(DEC).cards[0]!.labelName).toBe("Bill: Mobile");

    expect(value(await e.writer.rename("p", "Mobile", DEC)).name).toBe("Mobile");
    for (const m of [NOV, DEC]) expect(e.names(m)[0]).toBe("Mobile");
    expect(e.month(DEC).cards[0]!.amountCents).toBe(100);
    await e.writer.setLabel("p", null, NOV);
    await settle();
    expect(e.bodies("PATCH /v1/bill-types/p")).toEqual([{ labelId: "l", month: DEC }, { labelId: "k", month: DEC }, { name: "Mobile", month: DEC }, { clearLabel: true, month: NOV }]);
    expect(e.requests.filter((r) => r.call.startsWith("PATCH")).every((r) => r.query.get("today") === "2026-12-20")).toBe(true);
  });

  it("a label made here refetches the label list", async () => {
    const e = await setup();
    e.qc.setQueryData(["labels"], []);
    expect(value(await e.writer.createLabel("p", "Bill: Phone", DEC))).toMatchObject({ labelId: "new-label-1", labelName: "Bill: Phone" });
    expect(e.bodies("PATCH /v1/bill-types/p")).toEqual([{ newLabelName: "Bill: Phone", month: DEC }]);
    expect(e.qc.getQueryState(["labels"])?.isInvalidated).toBe(true);
    await settle();
  });
});

describe("removing and Undo", () => {
  it("shows at once from its month on with the totals, and Undo puts the card back in place", async () => {
    const e = await setup(START, [NOV, DEC, JAN]);
    const release = e.hold(/\/remove$/);
    const removing = e.writer.remove("p", DEC);
    await settle();
    expect([NOV, DEC, JAN].map((m) => e.names(m).length)).toEqual([2, 1, 1]);
    expect(e.month(DEC)).toMatchObject({ billsTotalCents: 0, withholdingTotalCents: 500 });
    void e.qc.refetchQueries({ queryKey: billKeys.month(DEC), exact: true }); // still lists it
    await settle();
    expect(e.names(DEC)).toEqual(["Rent holdout"]);
    await release();
    const removal = value(await removing);

    e.fail(/\/restore$/, { status: 409, body: { code: "undo_label_taken", message: "Can't undo.", field: null } });
    const refuse = e.writer.undoRemove(removal);
    expect(error(await refuse)).toMatchObject({ kind: "validation", message: "Can't undo." });
    expect(e.names(DEC)).toEqual(["Rent holdout"]);

    const held = e.hold(/\/restore$/);
    const undo = e.writer.undoRemove(removal);
    await settle();
    for (const m of [DEC, JAN]) expect(e.names(m)).toEqual(["Phone", "Rent holdout"]);
    expect(e.month(DEC).billsTotalCents).toBe(100);
    await held();
    expect((await undo).ok).toBe(true);
    expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
    expect(e.bodies("POST /v1/bill-types/p/restore").at(-1)).toEqual({ month: DEC, previous: { startMonth: "2026-01", labelId: null, labelFrom: null } });
  });

  it("a failed remove puts the card back; one already removed has no Undo", async () => {
    const e = await setup();
    e.fail(/\/remove$/, OFFLINE);
    expect(error(await e.writer.remove("p", DEC))?.message).toBe("You're offline. Changes weren't saved.");
    expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
    e.server.handle("POST", "/v1/bill-types/p/remove", { month: DEC });
    const again = value(await e.writer.remove("p", DEC));
    expect(again.canUndo).toBe(false);
    expect((await e.writer.undoRemove(again)).ok).toBe(false);
    expect(e.count("POST /v1/bill-types/p/restore")).toBe(0);
    await settle();
  });
});

describe("suggestions", () => {
  it("hide one, hide all, Undo in the old order, and Show suggestions", async () => {
    const e = await setup({ ...START, hidden: ["electricity", "internet", "trash", "insurance"] });
    expect(e.keys(DEC)).toEqual(["water", "gas", "tv"]);
    const release = e.hold(/dismiss$/);
    const hiding = e.writer.hideSuggestions(DEC, "gas");
    await settle();
    expect(e.keys(DEC)).toEqual(["water", "tv"]);
    await release();
    const one = value(await hiding);
    expect(one).toMatchObject({ month: DEC, all: false, suggestions: [{ key: "gas", name: "Gas" }] });
    const undo = e.writer.restoreSuggestions(one);
    await settle();
    expect(e.keys(DEC)).toEqual(["water", "gas", "tv"]);
    expect((await undo).ok).toBe(true);

    const all = value(await e.writer.hideSuggestions(DEC, null));
    expect(e.keys(DEC)).toEqual([]);
    expect(e.month(DEC).canRestoreSuggestions).toBe(true);
    await e.writer.restoreSuggestions(all);
    await settle();
    expect(e.keys(DEC)).toEqual(["water", "gas", "tv"]);
    // Only the server knows what else was hidden: it shows with the refetch.
    await e.writer.restoreSuggestions(null);
    await settle();
    expect(e.keys(DEC)).toEqual(["electricity", "water", "gas", "internet", "tv", "trash", "insurance"]);
    expect(e.requests.filter((r) => r.call.includes("bill-suggestions")).map((r) => r.body)).toEqual([{ keys: ["gas"] }, { keys: ["gas"] }, { all: true }, { keys: ["water", "gas", "tv"] }, { all: true }]);
  });

  it("a hide that fails shows them again", async () => {
    const e = await setup();
    e.fail(/dismiss$/, BOOM);
    expect((await e.writer.hideSuggestions(DEC, null)).ok).toBe(false);
    expect(e.keys(DEC)).toEqual(["gas", "tv"]);
    await settle();
  });
});

describe("overlapping writes and refetches", () => {
  it("one that fails after a later one saved, or while it's under way, keeps the later one", async () => {
    const e = await setup();
    const first = e.hold(/\/p\/remove$/, BOOM);
    const removing = e.writer.remove("p", DEC);
    await settle();
    expect((await e.writer.remove("r", DEC)).ok).toBe(true);
    await settle();
    expect(e.names(DEC)).toEqual([]);
    await first();
    expect((await removing).ok).toBe(false);
    expect(e.names(DEC)).toEqual(["Phone"]);

    const amount = e.hold(/^PUT .*balance$/);
    const balance = e.writer.setBalance(DEC, 9000);
    e.fail(/dismiss$/, BOOM);
    expect((await e.writer.hideSuggestions(DEC, "tv")).ok).toBe(false);
    await settle();
    expect(e.month(DEC)).toMatchObject({ balanceBeforeCents: 9000, leftCents: 8900 });
    expect(e.keys(DEC)).toEqual(["gas", "tv"]);
    await amount();
    expect((await balance).ok).toBe(true);
  });

  it("answers that arrive in the other order keep both changes", async () => {
    const e = await setup();
    const slow = e.hold(/^PUT .*\/types\/p$/, "answered");
    const amount = e.writer.setAmount("p", DEC, 700);
    await settle();
    expect((await e.writer.setBalance(DEC, 9000)).ok).toBe(true);
    // The amount's answer is from before the balance. Hold the refetch, so what shows is the writer's own.
    const refetch = e.hold(/GET \/v1\/bills\/2026-12$/);
    await slow();
    await amount;
    expect(e.month(DEC)).toMatchObject({ balanceBeforeCents: 9000, billsTotalCents: 700, leftCents: 7800 });
    await refetch();
    expect(e.month(DEC)).toMatchObject({ balanceBeforeCents: 9000, billsTotalCents: 700, leftCents: 7800 });
  });

  it("a load older than a saved change is asked again, also with no screen showing it", async () => {
    const e = await setup();
    const load = e.hold(/GET \/v1\/bills\/2027-01$/, "answered");
    const january = e.qc.prefetchQuery({ queryKey: billKeys.month(JAN), queryFn: () => e.writer.fetchMonth(JAN) });
    await settle();
    expect((await e.writer.remove("p", DEC)).ok).toBe(true);
    await load();
    await january;
    expect(e.names(JAN)).toEqual(["Rent holdout"]);
    expect(e.gets(JAN)).toBe(2);
  });

  it("a month a write only redraws stays as stale as it was", async () => {
    const e = await setup(START, [DEC, JAN]);
    e.unmount();
    await e.qc.invalidateQueries({ queryKey: billKeys.month(JAN), exact: true });
    const release = e.hold(/\/remove$/);
    const removing = e.writer.remove("p", DEC);
    await settle();
    expect(e.names(JAN)).toEqual(["Rent holdout"]);
    expect(e.qc.getQueryState(billKeys.month(JAN))?.isInvalidated).toBe(true);
    await release();
    await removing;
  });

  it("a balance starts the refetch it stopped again", async () => {
    const e = await setup();
    e.hold(/GET \/v1\/bills\/2026-12$/);
    e.server.handle("PUT", "/v1/bills/2026-12/types/p", { amountCents: 333 });
    void e.qc.refetchQueries({ queryKey: billKeys.month(DEC), exact: true });
    await settle();
    e.fail(/^PUT .*balance$/, BOOM);
    expect((await e.writer.setBalance(DEC, 9000)).ok).toBe(false);
    await settle();
    expect(e.month(DEC)).toMatchObject({ billsTotalCents: 333, balanceBeforeCents: null });
  });
});

describe("charts", () => {
  it("every chart refetches after any Bills write", async () => {
    const e = await setup();
    const open = renderHook(() => useBillHistory("p", DEC), { wrapper: e.wrapper });
    const other = billKeys.history("r", DEC);
    await waitFor(() => expect(open.result.current.data).toBeDefined());
    const removal: { current: unknown } = { current: null };
    const writes: [string, () => Promise<ApiResult<unknown>>][] = [
      ["amount", () => e.writer.setAmount("p", DEC, 900)],
      ["remove amount", () => e.writer.setAmount("p", DEC, null)],
      ["balance", () => e.writer.setBalance(DEC, 9000)],
      ["label", () => e.writer.setLabel("p", { id: "l", name: "Bill: Mobile" }, DEC)],
      ["new label", () => e.writer.createLabel("p", "Bill: Phone", DEC)],
      ["rename", () => e.writer.rename("p", "Mobile", DEC)],
      ["add", () => e.writer.add(e.suggested())],
      ["hide", () => e.writer.hideSuggestions(DEC, null)],
      ["show", () => e.writer.restoreSuggestions(null)],
      ["remove", async () => (removal.current = await e.writer.remove("p", DEC)) as ApiResult<unknown>],
      ["undo", () => e.writer.undoRemove(value(removal.current as Awaited<ReturnType<typeof e.writer.remove>>))],
    ];
    for (const [name, write] of writes) {
      e.qc.setQueryData(other, { points: [] });
      e.requests.length = 0;
      expect((await write()).ok, name).toBe(true);
      await settle();
      expect(e.count("GET /v1/bill-types/p/chart"), name).toBe(1);
      expect(e.qc.getQueryState(other)?.isInvalidated, name).toBe(true);
    }
    open.unmount();
  });

  it("a pending card has no chart to ask for; its old id gets the saved card's", async () => {
    const e = await setup();
    const release = e.hold(TYPES);
    const card = e.suggested();
    const chart = renderHook(() => useBillHistory(card.pendingId, DEC), { wrapper: e.wrapper });
    const adding = e.writer.add(card);
    await settle();
    expect(e.requests.some((r) => r.call.includes("/chart"))).toBe(false);
    await release();
    await adding;
    await waitFor(() => expect(chart.result.current.data?.points).toHaveLength(12));
    expect(e.requests.filter((r) => r.call.includes("/chart")).every((r) => r.call === "GET /v1/bill-types/new-1/chart")).toBe(true);
  });
});

describe("signing out", () => {
  it("during an add: nothing is written after it, no retry is sent, and the waiting writes end", async () => {
    const e = await setup();
    const release = e.hold(TYPES);
    const pending = e.suggested();
    const adding = e.writer.add(pending);
    const waiting = [e.writer.setLabel(pending.pendingId, { id: "k", name: "Kids" }, DEC), e.writer.remove(pending.pendingId, DEC)];
    await settle();
    const ended = peek(Promise.all(waiting));
    expect(ended.done).toBe(false);
    e.unmount();
    await e.signOut();
    // The add is still held.
    for (const w of waiting) expect(error(await w)?.kind).toBe("unauthorized");
    await release();
    await adding;
    await settle();
    expect(e.qc.getQueriesData({ queryKey: billKeys.all })).toEqual([]);
    expect(e.writer.savedCardId(pending.pendingId)).toBeNull();
    expect(error(await e.writer.rename(pending.pendingId, "Cable", DEC))?.kind).toBe("unauthorized");
    expect(e.requests.map((r) => r.call)).toEqual([ADD]);
  });

  it("an add that failed isn't sent again, and its createId isn't the next person's", async () => {
    const e = await setup();
    const release = e.hold(TYPES, OFFLINE);
    const pending = e.suggested();
    const adding = e.writer.add(pending);
    await settle();
    e.unmount();
    await e.signOut();
    await release();
    expect((await adding).ok).toBe(false);
    expect(e.count(ADD)).toBe(1);
    expect(e.suggested().createId).not.toBe(pending.createId);
  });

  it("a card, an Undo and a hide from before it are refused after it; another write's late answer isn't stored", async () => {
    const e = await setup();
    const removal = value(await e.writer.remove("p", DEC));
    const hidden = value(await e.writer.hideSuggestions(DEC, null));
    const card = e.writer.newCard({ month: DEC, kind: "bill", name: "Lawn care" });
    const release = e.hold(/^PUT .*balance$/);
    const balance = e.writer.setBalance(DEC, 9000);
    await settle();
    e.unmount();
    await e.signOut();
    e.requests.length = 0;
    await release();
    await balance;
    expect(e.month(DEC)).toBeUndefined();
    for (const r of [e.writer.add(card), e.writer.undoRemove(removal), e.writer.restoreSuggestions(hidden)]) expect(error(await r)?.kind).toBe("unauthorized");
    expect(e.requests).toEqual([]);
  });

  it("another family's data: the same", async () => {
    const e = await setup();
    const release = e.hold(TYPES);
    const pending = e.suggested();
    const adding = e.writer.add(pending);
    await settle();
    await act(() => swapDataSet(e.qc, holder.api, null));
    await settle();
    expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
    e.requests.length = 0;
    await release();
    await adding;
    await settle();
    expect(e.names(DEC)).toEqual(["Phone", "Rent holdout"]);
    expect(e.gets(DEC)).toBe(0);
  });
});

describe("the walkthrough", () => {
  const seen = (qc: QueryClient) => qc.getQueryData<Me>(accountKeys.me)?.seenGuides;
  beforeEach(() => localStorage.clear());

  it("is seen at once, also when /me refetches first; a failed save stays pending here and is sent again on the next /me", async () => {
    const e = await setup();
    renderHook(() => useMe(), { wrapper: e.wrapper });
    await waitFor(() => expect(seen(e.qc)).toEqual([]));
    e.me.status = 500;
    await act(() => e.writer.markWalkthroughSeen());
    expect(seen(e.qc)).toEqual(["bills"]);
    expect(JSON.parse(localStorage.getItem("pending_guides_u")!)).toEqual(["bills"]);
    // A month load no longer sends it; the next /me does (shared markGuideSeen, design/onboarding/plan.md §7.1).
    await act(() => e.qc.refetchQueries({ queryKey: billKeys.month(DEC) }));
    await settle();
    expect(e.count("PUT /v1/me/guides/bills")).toBe(1);
    e.me.status = 200;
    await act(() => e.qc.refetchQueries({ queryKey: accountKeys.me }));
    expect(e.count("GET /v1/me")).toBe(2);
    expect(seen(e.qc)).toEqual(["bills"]);
    await settle();
    expect(e.count("PUT /v1/me/guides/bills")).toBe(2);
    expect(localStorage.getItem("pending_guides_u")).toBe("[]");
  });

  it("a save that fails after a sign-out isn't sent for the next person, who hasn't seen it", async () => {
    const e = await setup();
    renderHook(() => useMe(), { wrapper: e.wrapper });
    await waitFor(() => expect(seen(e.qc)).toEqual([]));
    e.me.status = 500;
    const release = e.hold(/guides/);
    const marking = e.writer.markWalkthroughSeen();
    await settle();
    e.unmount();
    await e.signOut();
    await release();
    await marking;
    e.me.userId = "someone-else";
    await e.qc.fetchQuery({ queryKey: billKeys.month(DEC), queryFn: () => e.writer.fetchMonth(DEC) });
    renderHook(() => useMe(), { wrapper: e.wrapper });
    await waitFor(() => expect(seen(e.qc)).toEqual([]));
    await settle();
    expect(e.count("PUT /v1/me/guides/bills")).toBe(1);
    // Still pending for the person who closed it, for their next sign-in.
    expect(JSON.parse(localStorage.getItem("pending_guides_u")!)).toEqual(["bills"]);
  });
});
