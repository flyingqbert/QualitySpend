import { QueryClient } from "@tanstack/react-query";
import createClient from "openapi-fetch";
import { describe, expect, it } from "vitest";
import categories from "../../test/fixtures/categories.json";
import type { ApiPaths } from "@/api/client";
import { categoryKeys, CategoryWriter } from "./categories";
import type { Category } from "./transactions";
import { txKeys } from "./txnCache";
import { EMPTY_FILTER } from "./txnFilter";

/**
 * The category writer against the typed client over a scripted fetch: reorder sends the active ids then the archived
 * ones (the server wants every category once) and a failure puts both cached lists back; once a write lands, cached
 * transaction rows, details and the review queue refetch, since they show category names.
 */

const ACTIVE = categories as Category[];
const PETS: Category = { id: "cat-pets", name: "Pets", position: 7, monthlyBudgetCents: null, rollover: false, archived: true };
const ALL = [...ACTIVE, PETS];

type Reply = { status: number; body?: unknown };

function setup(reply: (method: string, path: string, body: unknown) => Reply) {
  const sent: { method: string; path: string; body: unknown }[] = [];
  const api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      sent.push({ method: req.method, path, body });
      const r = reply(req.method, path, body);
      return new Response(r.body === undefined ? null : JSON.stringify(r.body), { status: r.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  qc.setQueryData(categoryKeys.active, ACTIVE);
  qc.setQueryData(categoryKeys.withArchived, ALL);
  return { qc, sent, writer: new CategoryWriter(api, qc) };
}

const order = (list: Category[] | undefined) => [...(list ?? [])].sort((a, b) => a.position - b.position).map((c) => c.id);

describe("CategoryWriter.reorder", () => {
  const moved = [ACTIVE[1]!.id, ACTIVE[0]!.id, ...ACTIVE.slice(2).map((c) => c.id)];

  it("sends the active ids in the new order, then the archived ones", async () => {
    const { qc, sent, writer } = setup(() => ({ status: 204 }));
    const r = await writer.reorder(moved);
    expect(r.ok).toBe(true);
    expect(sent.find((s) => s.path === "/v1/categories/reorder")!.body).toEqual({ ids: [...moved, PETS.id] });
    expect(order(qc.getQueryData(categoryKeys.active))).toEqual(moved);
    expect(order(qc.getQueryData(categoryKeys.withArchived))).toEqual([...moved, PETS.id]);
  });

  it("a failure puts the positions back in both the active and the with-archived lists", async () => {
    const { qc, writer } = setup(() => ({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    const r = await writer.reorder(moved);
    expect(r.ok).toBe(false);
    expect(qc.getQueryData<Category[]>(categoryKeys.active)!.map((c) => [c.id, c.position])).toEqual(ACTIVE.map((c) => [c.id, c.position]));
    expect(qc.getQueryData<Category[]>(categoryKeys.withArchived)!.map((c) => [c.id, c.position])).toEqual(ALL.map((c) => [c.id, c.position]));
  });
});

describe("after a category write", () => {
  it("cached transaction lists, details and the review queue refetch (a rename shows on rows and filters)", async () => {
    const dining = ACTIVE.find((c) => c.id === "cat-dining")!;
    const { qc, writer } = setup((method) => (method === "PATCH" ? { status: 200, body: { ...dining, name: "Restaurants" } } : { status: 404 }));
    const list = txKeys.list(EMPTY_FILTER);
    qc.setQueryData(list, { pages: [], pageParams: [] });
    qc.setQueryData(txKeys.one("txn-chipotle"), { id: "txn-chipotle" });
    qc.setQueryData(txKeys.reviewQueue, { pages: [], pageParams: [] });
    const r = await writer.update("cat-dining", { name: "Restaurants", monthlyBudgetCents: dining.monthlyBudgetCents, rollover: dining.rollover });
    expect(r.ok).toBe(true);
    for (const key of [list, txKeys.one("txn-chipotle"), txKeys.reviewQueue]) expect(qc.getQueryState(key)?.isInvalidated).toBe(true);
  });
});
