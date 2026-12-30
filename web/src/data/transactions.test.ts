import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";
import rules from "../../test/fixtures/rules.json";
import fixture from "../../test/fixtures/transactions.json";
import type { Api } from "@/api/client";
import { applyBulkChange, TxnWriter } from "./transactions";
import { txKeys, type TxnPages } from "./txnCache";
import { EMPTY_FILTER, type Txn } from "./txnFilter";

/**
 * TxnWriter against a real QueryClient and a scripted Api (openapi-fetch's `{ data, error, response }` shape):
 * optimistic patches, rollback in every cached list, per-row bursts and Undo's partial failure.
 */

const rows = fixture.items as Txn[];
const byId = (id: string) => structuredClone(rows.find((t) => t.id === id)!);

type Res = { data?: unknown; error?: unknown; response: Response };
const ok = (data: unknown, status = 200): Res => ({ data, response: new Response(null, { status }) });
const fail = (status = 500): Res => ({ error: { code: "internal", message: "boom", field: null }, response: new Response(null, { status }) });

function deferred() {
  let resolve!: (r: Res) => void;
  const promise = new Promise<Res>((res) => (resolve = res));
  return { promise, resolve };
}

type Call = { method: string; path: string; init: { body?: unknown; params?: { path?: { id?: string } } } };

/** An Api whose answers come from [answer] (a value or a promise), recording every call. */
function fakeApi(answer: (c: Call) => Res | Promise<Res>) {
  const calls: Call[] = [];
  const method = (name: string) => (path: string, init: Call["init"] = {}) => {
    const c = { method: name, path, init };
    calls.push(c);
    return Promise.resolve(answer(c));
  };
  const api = { GET: method("GET"), POST: method("POST"), PUT: method("PUT"), PATCH: method("PATCH"), DELETE: method("DELETE") } as unknown as Api;
  return { api, calls };
}

const ALL = txKeys.list(EMPTY_FILTER);
const DINING = txKeys.list({ ...EMPTY_FILTER, category: ["cat-dining"] });
const REVIEW = txKeys.list({ ...EMPTY_FILTER, review: true });
const page = (items: Txn[]): TxnPages => ({ pages: [{ items: structuredClone(items), nextCursor: null }], pageParams: [null] });

function seeded() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  qc.setQueryData(ALL, page(rows));
  qc.setQueryData(DINING, page(rows.filter((t) => t.categoryId === "cat-dining")));
  qc.setQueryData(REVIEW, page(rows.filter((t) => t.needsReview)));
  qc.setQueryData(txKeys.reviewQueue, page(rows.filter((t) => t.needsReview)));
  qc.setQueryData(txKeys.one("txn-chipotle"), byId("txn-chipotle"));
  const row = (key: readonly unknown[], id = "txn-chipotle") => qc.getQueryData<TxnPages>(key)!.pages[0]!.items.find((t) => t.id === id);
  const ids = (key: readonly unknown[]) => qc.getQueryData<TxnPages>(key)!.pages[0]!.items.map((t) => t.id);
  return { qc, row, ids };
}

describe("TxnWriter", () => {
  it("categorize sends the id, files it as manual at once, and a failure restores it in every list, the detail and the queue", async () => {
    const { qc, row, ids } = seeded();
    const reply = deferred();
    const { api, calls } = fakeApi(() => reply.promise);
    const w = new TxnWriter(api, qc);
    const diningBefore = ids(DINING);

    const pending = w.categorize(byId("txn-chipotle"), "cat-groceries");
    await new Promise((r) => setTimeout(r, 0));
    expect(row(ALL)).toMatchObject({ categoryId: "cat-groceries", categorySource: "manual", splits: [] });
    expect(row(REVIEW)?.categorySource).toBe("manual");
    expect(row(txKeys.reviewQueue)?.categoryId).toBe("cat-groceries");
    expect(qc.getQueryData<Txn>(txKeys.one("txn-chipotle"))?.categoryId).toBe("cat-groceries");
    expect(row(DINING)).toBeUndefined();
    expect(calls[0]).toMatchObject({ method: "PATCH", path: "/v1/transactions/{id}", init: { params: { path: { id: "txn-chipotle" } }, body: { categoryId: "cat-groceries" } } });

    reply.resolve(fail());
    const r = await pending;
    expect(r.ok).toBe(false);
    expect(!r.ok && r.error.message).toBe("Something went wrong. Try again.");
    expect(row(ALL)).toEqual(byId("txn-chipotle"));
    expect(row(REVIEW)).toEqual(byId("txn-chipotle"));
    expect(row(txKeys.reviewQueue)).toEqual(byId("txn-chipotle"));
    expect(qc.getQueryData(txKeys.one("txn-chipotle"))).toEqual(byId("txn-chipotle"));
    expect(ids(DINING)).toEqual(diningBefore);
  });

  it("categorize to Uncategorized sends clearCategory", async () => {
    const { qc, row } = seeded();
    const { api, calls } = fakeApi((c) => ok({ ...byId("txn-chipotle"), categoryId: null, categorySource: "manual", ...(c.init.body as object) }));
    await new TxnWriter(api, qc).categorize(byId("txn-chipotle"), null);
    expect(calls[0]!.init.body).toEqual({ clearCategory: true });
    expect(row(ALL)).toMatchObject({ categoryId: null, categorySource: "manual" });
  });

  it("two writes to one row, the first fails: the row ends as the second's server copy, nothing refetches", async () => {
    const { qc, row } = seeded();
    const first = deferred();
    const second = deferred();
    const { api } = fakeApi((c) => ((c.init.body as { categoryId?: string }).categoryId ? first.promise : second.promise));
    const w = new TxnWriter(api, qc);
    const a = w.categorize(byId("txn-chipotle"), "cat-groceries");
    const b = w.markReviewed(byId("txn-chipotle"));
    await new Promise((r) => setTimeout(r, 0));
    expect(row(ALL)).toMatchObject({ categoryId: "cat-groceries", needsReview: false });
    expect(row(REVIEW)).toBeUndefined();

    first.resolve(fail());
    expect((await a).ok).toBe(false);
    // B is still in flight: its patch stays (A's failure doesn't roll anything back yet or refetch).
    expect(row(ALL)).toMatchObject({ needsReview: false });
    expect(qc.getQueryState(ALL)?.isInvalidated).toBe(false);

    const serverB = { ...byId("txn-chipotle"), needsReview: false };
    second.resolve(ok(serverB));
    expect((await b).ok).toBe(true);
    expect(row(ALL)).toEqual(serverB); // Dining out again: A's failed patch is gone
    expect(row(DINING)).toEqual(serverB); // back in the list A's patch had removed it from
    expect(row(REVIEW)).toBeUndefined(); // reviewed on the server
    expect(qc.getQueryData(txKeys.one("txn-chipotle"))).toEqual(serverB);
    expect(qc.getQueryState(ALL)?.isInvalidated).toBe(false);
  });

  it("two writes that both fail: the row is back as it was before either", async () => {
    const { qc, row, ids } = seeded();
    const { api } = fakeApi(() => fail());
    const w = new TxnWriter(api, qc);
    const reviewBefore = ids(REVIEW);
    await Promise.all([w.categorize(byId("txn-chipotle"), "cat-groceries"), w.markReviewed(byId("txn-chipotle"))]);
    expect(row(ALL)).toEqual(byId("txn-chipotle"));
    expect(ids(REVIEW)).toEqual(reviewBefore);
    expect(row(DINING)).toEqual(byId("txn-chipotle"));
  });

  it("Undo: /restore saved but the split lines didn't: the cache shows the restored row and the error is returned", async () => {
    const { qc, row } = seeded();
    const target = byId("txn-target"); // split Household / Kids & school
    const filed: Txn = { ...target, categoryId: "cat-groceries", categorySource: "manual", splits: [] };
    qc.setQueryData(ALL, page(rows.map((t) => (t.id === target.id ? filed : t))));
    const restored = { ...target, splits: [] }; // /restore puts category etc. back; lines are a separate call
    const { api, calls } = fakeApi((c) => (c.method === "POST" ? ok({ restored: 1, skipped: 0, items: [restored] }) : fail()));
    const r = await new TxnWriter(api, qc).restore(target);
    expect(calls.map((c) => `${c.method} ${c.path}`)).toEqual(["POST /v1/transactions/restore", "PUT /v1/transactions/{id}/splits"]);
    expect(r.ok).toBe(false);
    expect(row(ALL, target.id)).toEqual(restored);
  });

  it("Always categorize updates an existing Merchant-is rule, or creates one, applied to past purchases", async () => {
    const { qc } = seeded();
    const { api, calls } = fakeApi((c) => (c.method === "GET" ? ok(rules) : ok({ rule: { ...rules[0], id: "rule-x" }, applied: null })));
    const w = new TxnWriter(api, qc);

    expect((await w.alwaysCategorize(" wayzata public schools ", "cat-shopping")).ok).toBe(true);
    expect(calls.at(-1)).toMatchObject({
      method: "PUT",
      path: "/v1/rules/{id}",
      init: {
        params: { path: { id: "rule-schools" } },
        body: { field: "merchant", op: "is", value: "Wayzata Public Schools", categoryId: "cat-shopping", labelIds: ["label-kids"], enabled: true, applyToPast: true },
      },
    });

    // "Holiday" is a contains rule, not Merchant is: a new rule.
    expect((await w.alwaysCategorize("Holiday", "cat-gas")).ok).toBe(true);
    expect(calls.at(-1)).toMatchObject({ method: "POST", path: "/v1/rules", init: { body: { field: "merchant", op: "is", value: "Holiday", categoryId: "cat-gas", applyToPast: true } } });
    expect(qc.getQueryState(ALL)?.isInvalidated).toBe(true); // past purchases changed on the server
  });

  it("bulk patches every selected row in every list at once, and a failure puts each back where it was", async () => {
    const { qc, row, ids } = seeded();
    const reply = deferred();
    const { api, calls } = fakeApi(() => reply.promise);
    const w = new TxnWriter(api, qc);
    const reviewBefore = ids(REVIEW);
    const queueBefore = ids(txKeys.reviewQueue);
    const picked = ["txn-chipotle", "txn-amazon"];

    const pending = w.bulk({ ids: picked }, { kind: "reviewed", reviewed: true });
    await new Promise((r) => setTimeout(r, 0));
    expect(calls[0]).toMatchObject({ method: "POST", path: "/v1/transactions/bulk", init: { body: { ids: picked, reviewed: true } } });
    for (const id of picked) {
      expect(row(ALL, id)?.needsReview).toBe(false);
      expect(row(REVIEW, id)).toBeUndefined();
      expect(row(txKeys.reviewQueue, id)).toBeUndefined();
    }
    expect(qc.getQueryData<Txn>(txKeys.one("txn-chipotle"))?.needsReview).toBe(false);

    reply.resolve(fail());
    const r = await pending;
    expect(r.ok).toBe(false);
    expect(ids(REVIEW)).toEqual(reviewBefore);
    expect(ids(txKeys.reviewQueue)).toEqual(queueBefore);
    for (const id of picked) expect(row(ALL, id)).toEqual(byId(id));
    expect(qc.getQueryData<Txn>(txKeys.one("txn-chipotle"))).toEqual(byId("txn-chipotle"));
  });

  it("bulk by filter sends the filter and the count shown, patches that list's loaded rows, and refetches lists after", async () => {
    const { qc, row } = seeded();
    const { api, calls } = fakeApi(() => ok({ updated: 2, previous: [] }));
    const w = new TxnWriter(api, qc);
    const dining = { ...EMPTY_FILTER, category: ["cat-dining"] };
    const diningIds = rows.filter((t) => t.categoryId === "cat-dining").map((t) => t.id);

    const r = await w.bulk({ filter: dining, expectedCount: 2 }, { kind: "addLabel", labelId: "lbl-kids" });
    expect(r.ok).toBe(true);
    expect(calls[0]!.init.body).toMatchObject({ filter: { category: ["cat-dining"], needsReview: null, search: null, overview: false }, expectedCount: 2, addLabelIds: ["lbl-kids"] });
    expect(calls[0]!.init.body).not.toHaveProperty("ids");
    for (const id of diningIds) expect(row(ALL, id)?.labelIds).toContain("lbl-kids");
    expect(qc.getQueryState(ALL)?.isInvalidated).toBe(true);
    expect(qc.getQueryState(txKeys.reviewQueue)?.isInvalidated).toBe(true);
  });

  it("a bulk category is manual and drops the rule link; Undo sends the previous state back (rule link included) and shows the server's rows", async () => {
    const { qc, row } = seeded();
    const holiday = byId("txn-holiday");
    expect(holiday).toMatchObject({ categorySource: "rule", ruleId: "rule-holiday" });
    const previous = [{ id: holiday.id, categoryId: holiday.categoryId, categorySource: holiday.categorySource, ruleId: holiday.ruleId, excluded: false, needsReview: holiday.needsReview, labelIds: holiday.labelIds }];
    const { api, calls } = fakeApi((c) =>
      c.path === "/v1/transactions/bulk" ? ok({ updated: 1, previous }) : ok({ restored: 1, skipped: 0, items: [holiday] }),
    );
    const w = new TxnWriter(api, qc);

    const r = await w.bulk({ ids: [holiday.id] }, { kind: "category", categoryId: "cat-groceries" });
    expect(row(ALL, holiday.id)).toMatchObject({ categoryId: "cat-groceries", categorySource: "manual", ruleId: null });
    expect(r.ok && r.value.previous).toEqual(previous);

    const u = await w.restoreMany(r.ok ? r.value.previous : []);
    expect(u.ok && u.value).toMatchObject({ restored: 1, skipped: 0 });
    expect(calls[1]).toMatchObject({ method: "POST", path: "/v1/transactions/restore", init: { body: { items: previous } } });
    expect(row(ALL, holiday.id)).toEqual(holiday);
  });

  it("a bulk category marks rows reviewed and leaves a split purchase as it was, lines and all", async () => {
    const { qc, row } = seeded();
    const target = { ...byId("txn-target"), needsReview: true }; // split Household / Kids & school
    expect(target.splits).toHaveLength(2);
    qc.setQueryData(ALL, page(rows.map((t) => (t.id === target.id ? target : t))));
    const reply = deferred();
    const { api, calls } = fakeApi(() => reply.promise);
    const w = new TxnWriter(api, qc);

    const pending = w.bulk({ ids: ["txn-chipotle", target.id] }, { kind: "category", categoryId: "cat-groceries" });
    await new Promise((r) => setTimeout(r, 0));
    expect(calls[0]!.init.body).toEqual({ ids: ["txn-chipotle", target.id], categoryId: "cat-groceries", markReviewed: true });
    expect(row(ALL)).toMatchObject({ categoryId: "cat-groceries", categorySource: "manual", needsReview: false });
    expect(row(ALL, target.id)).toEqual(target);

    reply.resolve(ok({ updated: 1, previous: [], splitsKept: 1, reviewed: 1 }));
    expect((await pending).ok).toBe(true);
    expect(row(ALL, target.id)).toEqual(target);
    // A label still reaches it.
    expect(applyBulkChange(target, { kind: "addLabel", labelId: "lbl-trip" }).labelIds).toContain("lbl-trip");
  });

  it("single-row Undo keeps a rule-filed row's rule link", async () => {
    const { qc } = seeded();
    const holiday = byId("txn-holiday");
    const { api, calls } = fakeApi(() => ok({ restored: 1, skipped: 0, items: [holiday] }));
    await new TxnWriter(api, qc).restore(holiday);
    expect(calls[0]!.init.body).toEqual({
      items: [{ id: holiday.id, categoryId: holiday.categoryId, categorySource: "rule", ruleId: "rule-holiday", excluded: holiday.excluded, needsReview: holiday.needsReview, labelIds: holiday.labelIds }],
    });
  });
});

describe("TxnWriter › Pay from savings", () => {
  const couch = { id: "goal-couch", name: "Couch", savedCents: 10_000 };
  const costco = () => byId("txn-costco");
  const paidRow = { ...costco(), excluded: true, paidFromGoal: { goalId: "goal-couch", goalName: "Couch", entryId: "entry-paid", amountCents: 10_000 } };
  const goalAfter = { id: "goal-couch", name: "Couch", status: "paid", savedCents: 0 };

  it("pays at once with a pending line of what the goal holds; a 500 restores the row and says why", async () => {
    const { qc, row } = seeded();
    const reply = deferred();
    const { api, calls } = fakeApi(() => reply.promise);
    const w = new TxnWriter(api, qc);
    const pending = w.payFromGoal(costco(), couch);
    await new Promise((r) => setTimeout(r, 0));
    // At most what the goal holds ($100 of $212.63), marked pending until the server answers.
    expect(row(ALL, "txn-costco")?.paidFromGoal).toEqual({ goalId: "goal-couch", goalName: "Couch", entryId: "pending-txn-costco", amountCents: 10_000 });
    expect(calls[0]).toMatchObject({ method: "POST", path: "/v1/transactions/{id}/paid-from-goal", init: { body: { goalId: "goal-couch" } } });
    reply.resolve(fail());
    const r = await pending;
    expect(!r.ok && r.error.message).toBe("Something went wrong. Try again.");
    expect(row(ALL, "txn-costco")).toEqual(costco());
  });

  it("Remove is refused while the payment is still saving (no request)", async () => {
    const { qc } = seeded();
    const { api, calls } = fakeApi(() => ok(null));
    const pendingRow = { ...costco(), paidFromGoal: { goalId: "goal-couch", goalName: "Couch", entryId: "pending-txn-costco", amountCents: 10_000 } };
    const r = await new TxnWriter(api, qc).removePaidFromGoal(pendingRow);
    expect(!r.ok && r.error.message).toBe("Still saving. Try again in a moment.");
    expect(calls).toHaveLength(0);
  });

  it("pay, then Remove, then pay again (Undo): each takes the server's row and returns its goal", async () => {
    const { qc, row } = seeded();
    const { api, calls } = fakeApi((c) =>
      c.method === "POST" ? ok({ transaction: paidRow, goal: goalAfter }) : ok({ transaction: costco(), goal: { ...goalAfter, status: "active", savedCents: 10_000 } }),
    );
    const w = new TxnWriter(api, qc);
    const paid = await w.payFromGoal(costco(), couch);
    expect(paid.ok && paid.value.goal).toEqual(goalAfter);
    expect(row(ALL, "txn-costco")).toEqual(paidRow);
    const back = await w.removePaidFromGoal(row(ALL, "txn-costco")!);
    expect(back.ok && back.value.goal.status).toBe("active");
    expect(row(ALL, "txn-costco")?.paidFromGoal).toBeNull();
    await w.payFromGoal(row(ALL, "txn-costco")!, couch);
    expect(row(ALL, "txn-costco")).toEqual(paidRow);
    expect(calls.map((c) => c.method)).toEqual(["POST", "DELETE", "POST"]);
  });
});
