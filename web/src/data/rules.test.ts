import { QueryClient } from "@tanstack/react-query";
import createClient from "openapi-fetch";
import { describe, expect, it } from "vitest";
import fixture from "../../test/fixtures/rules.json";
import type { ApiPaths } from "@/api/client";
import { ruleKeys, RuleWriter } from "./rules";
import type { Rule } from "./transactions";
import { txKeys } from "./txnCache";
import { EMPTY_FILTER } from "./txnFilter";

/**
 * The rule writer against the typed client over a scripted fetch: on/off, delete and reorder show at once and go back
 * when the server says no; a rollback never undoes a newer write; Run all rules (and a rule applied to past
 * transactions) refetches cached transaction lists and the review queue, since rule-filed rows leave Needs review.
 */

const RULES = fixture as Rule[];
type Reply = { status: number; body?: unknown };
const BOOM: Reply = { status: 500, body: { code: "internal", message: "Boom", field: null } };

function setup(reply: (method: string, path: string, body: unknown) => Reply | Promise<Reply>) {
  const sent: { method: string; path: string; body: unknown }[] = [];
  const api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      sent.push({ method: req.method, path, body });
      const r = await reply(req.method, path, body);
      return new Response(r.body === undefined ? null : JSON.stringify(r.body), { status: r.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  qc.setQueryData(ruleKeys.all, structuredClone(RULES));
  return { qc, sent, writer: new RuleWriter(api, qc) };
}

const cached = (qc: QueryClient) => qc.getQueryData<Rule[]>(ruleKeys.all)!;
const saved = (body: unknown, id: string) => ({ status: 200, body: { rule: { ...RULES.find((r) => r.id === id)!, ...(body as object), id }, applied: null } });

describe("RuleWriter", () => {
  it("setEnabled sends the whole rule with enabled flipped, shows it at once and keeps the server's row", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const { qc, sent, writer } = setup(async (_m, _p, body) => {
      await gate;
      return saved(body, "rule-costco");
    });
    const pending = writer.setEnabled("rule-costco", false);
    await Promise.resolve();
    await new Promise((r) => setTimeout(r, 0));
    expect(cached(qc).find((r) => r.id === "rule-costco")!.enabled).toBe(false);
    release();
    expect((await pending).ok).toBe(true);
    expect(sent[0]).toEqual({
      method: "PUT",
      path: "/v1/rules/rule-costco",
      body: { field: "merchant", op: "contains", value: "Costco", categoryId: "cat-groceries", labelIds: [], enabled: false, applyToPast: false },
    });
  });

  it("a failed setEnabled puts the switch back and says why", async () => {
    const { qc, writer } = setup(() => BOOM);
    const r = await writer.setEnabled("rule-holiday", false);
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.error.message).toBeTruthy();
    expect(cached(qc).find((r) => r.id === "rule-holiday")!.enabled).toBe(true);
  });

  it("a rollback doesn't undo a newer write to the same rule", async () => {
    let n = 0;
    const { qc, writer } = setup(async (_m, _p, body) => (++n === 1 ? BOOM : saved(body, "rule-holiday")));
    const first = writer.setEnabled("rule-holiday", false);
    const second = writer.update("rule-holiday", { field: "merchant", op: "contains", value: "Holiday Station", categoryId: "cat-gas", labelIds: [], enabled: true }, false);
    await Promise.all([first, second]);
    expect(cached(qc).find((r) => r.id === "rule-holiday")!.value).toBe("Holiday Station");
  });

  it("delete removes the row at once and brings it back if the server refuses", async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const { qc, writer } = setup(async () => {
      await gate;
      return BOOM;
    });
    const pending = writer.delete("rule-schools");
    await new Promise((r) => setTimeout(r, 0));
    expect(cached(qc).map((r) => r.id)).toEqual(["rule-holiday", "rule-costco"]);
    release();
    expect((await pending).ok).toBe(false);
    expect(cached(qc).map((r) => r.id)).toEqual(["rule-holiday", "rule-schools", "rule-costco"]);
  });

  it("reorder sends every id in the new order and restores the old order on failure", async () => {
    const { qc, sent, writer } = setup(() => BOOM);
    const r = await writer.reorder(["rule-costco", "rule-holiday", "rule-schools"]);
    expect(r.ok).toBe(false);
    expect(sent[0]).toEqual({ method: "POST", path: "/v1/rules/reorder", body: { ids: ["rule-costco", "rule-holiday", "rule-schools"] } });
    expect(cached(qc).map((r) => r.id)).toEqual(["rule-holiday", "rule-schools", "rule-costco"]);
  });

  it("create adds the server's rule; not applied to the past, transactions stay cached", async () => {
    const { qc, writer } = setup((_m, _p, body) => ({ status: 201, body: { rule: { id: "rule-new", position: 3, ...(body as object) }, applied: null } }));
    qc.setQueryData(txKeys.list(EMPTY_FILTER), { pages: [], pageParams: [] });
    const r = await writer.create({ field: "amount", op: "gt", value: "50.00", categoryId: "cat-household", labelIds: [], enabled: true }, false);
    expect(r.ok).toBe(true);
    expect(cached(qc).map((x) => x.id)).toEqual(["rule-holiday", "rule-schools", "rule-costco", "rule-new"]);
    expect(qc.getQueryState(txKeys.list(EMPTY_FILTER))!.isInvalidated).toBe(false);
  });

  it("Run all rules refetches transaction lists, details and the review queue", async () => {
    const { qc, sent, writer } = setup(() => ({ status: 200, body: { matched: 5, updated: 2 } }));
    qc.setQueryData(txKeys.list(EMPTY_FILTER), { pages: [], pageParams: [] });
    qc.setQueryData(txKeys.reviewQueue, { pages: [], pageParams: [] });
    qc.setQueryData(txKeys.one("txn-amazon"), { id: "txn-amazon" });
    const r = await writer.applyAll();
    expect(r).toEqual({ ok: true, value: { matched: 5, updated: 2 } });
    expect(sent.map((s) => `${s.method} ${s.path}`)).toEqual(["POST /v1/rules/apply"]);
    for (const key of [txKeys.list(EMPTY_FILTER), txKeys.reviewQueue, txKeys.one("txn-amazon")]) expect(qc.getQueryState(key)!.isInvalidated).toBe(true);
  });
});
