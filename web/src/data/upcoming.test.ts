import { QueryClient, QueryObserver } from "@tanstack/react-query";
import createClient from "openapi-fetch";
import { describe, expect, it } from "vitest";
import fixture from "../../test/fixtures/upcoming.json";
import type { ApiPaths } from "@/api/client";
import { upcomingKeys, UpcomingWriter, type UpcomingList } from "./upcoming";

/**
 * The Upcoming writer (shared `UpcomingRepositoryImpl`'s twin) against the typed client over a scripted fetch: Not
 * recurring and Undo / Bring back show at once and roll back in place; writes reach the server one at a time, in order;
 * a list fetched while a write is under way keeps the cache; a 404 refetches.
 */

const SAMPLE = fixture as UpcomingList;
const XCEL = "s_sampleXcel00000";
const XCEL_INDEX = SAMPLE.items.findIndex((i) => i.id === XCEL);
type Reply = { status: number; body?: unknown };
const BOOM: Reply = { status: 500, body: { code: "internal", message: "Boom", field: null } };
const NOT_FOUND: Reply = { status: 404, body: { code: "not_found", message: "Not found", field: null } };
const ok = (id: string, dismissed: boolean): Reply => ({ status: 200, body: { id, dismissed } });

/** A promise you resolve later: holds a reply until the test says so. */
function gate() {
  let open!: () => void;
  const p = new Promise<void>((r) => (open = r));
  return { p, open };
}
const tick = () => new Promise((r) => setTimeout(r, 0));

function setup(reply: (method: string, path: string) => Reply | Promise<Reply>, opts: { watched?: boolean } = {}) {
  const sent: { method: string; path: string }[] = [];
  const api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      sent.push({ method: req.method, path });
      const r = await reply(req.method, path);
      return new Response(r.body === undefined ? null : JSON.stringify(r.body), { status: r.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const writer = new UpcomingWriter(api, qc);
  qc.setQueryDefaults(upcomingKeys.list, { queryFn: () => writer.fetch() });
  qc.setQueryData(upcomingKeys.list, structuredClone(SAMPLE));
  // A page showing the list: invalidation refetches it (as `useUpcoming` would).
  const unsubscribe = opts.watched === false ? () => {} : new QueryObserver(qc, { queryKey: upcomingKeys.list }).subscribe(() => {});
  return { qc, sent, writer, unsubscribe };
}

const cached = (qc: QueryClient) => qc.getQueryData<UpcomingList>(upcomingKeys.list)!;
const ids = (qc: QueryClient) => cached(qc).items.map((i) => i.id);
const hidden = (qc: QueryClient) => cached(qc).dismissed.map((d) => d.merchant);
const gets = (sent: { method: string; path: string }[]) => sent.filter((s) => s.method === "GET" && s.path === "/v1/upcoming").length;
/** The server's list once Xcel is hidden. */
const withoutXcel = (): UpcomingList => ({
  ...structuredClone(SAMPLE),
  items: SAMPLE.items.filter((i) => i.id !== XCEL),
  dismissed: [...SAMPLE.dismissed, { id: XCEL, merchant: "Xcel Energy" }].sort((a, b) => a.merchant.localeCompare(b.merchant)),
});

describe("UpcomingWriter", () => {
  it("Not recurring hides the row at once and lists the merchant as hidden, sorted", async () => {
    const g = gate();
    const { qc, writer } = setup(async (m) => {
      if (m === "POST") await g.p;
      return m === "POST" ? ok(XCEL, true) : { status: 200, body: withoutXcel() };
    });
    const pending = writer.dismiss(XCEL);
    expect(ids(qc)).not.toContain(XCEL);
    expect(hidden(qc)).toEqual(["Venmo", "Xcel Energy", "YMCA"]);
    g.open();
    expect((await pending).ok).toBe(true);
  });

  it("a failed Not recurring puts the row back at the same index and leaves the hidden list as it was", async () => {
    const { qc, sent, writer } = setup((m) => (m === "POST" ? BOOM : { status: 200, body: SAMPLE }));
    const r = await writer.dismiss(XCEL);
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.error.message).toBe("Something went wrong. Try again.");
    expect(ids(qc)).toEqual(SAMPLE.items.map((i) => i.id));
    expect(ids(qc)[XCEL_INDEX]).toBe(XCEL);
    expect(hidden(qc)).toEqual(["Venmo", "YMCA"]);
    await tick();
    // Not a 404: nothing to refetch.
    expect(gets(sent)).toBe(0);
  });

  it("an Undo tapped while its dismiss is in flight waits for it: the server sees dismiss, then restore", async () => {
    const g = gate();
    const { qc, sent, writer } = setup(async (m, path) => {
      if (path.endsWith("/dismiss")) {
        await g.p;
        return ok(XCEL, true);
      }
      if (path.endsWith("/restore")) return ok(XCEL, false);
      return { status: 200, body: structuredClone(SAMPLE) };
    });
    const dismiss = writer.dismiss(XCEL);
    const restore = writer.restore(XCEL);
    await tick();
    expect(sent.map((s) => s.path)).toEqual([`/v1/upcoming/${XCEL}/dismiss`]);
    // Undo shows at once: the row is back in place.
    expect(ids(qc)[XCEL_INDEX]).toBe(XCEL);
    g.open();
    expect((await dismiss).ok).toBe(true);
    expect((await restore).ok).toBe(true);
    expect(sent.filter((s) => s.method === "POST").map((s) => s.path)).toEqual([`/v1/upcoming/${XCEL}/dismiss`, `/v1/upcoming/${XCEL}/restore`]);
    expect(ids(qc)[XCEL_INDEX]).toBe(XCEL);
  });

  it("a failed Undo hides the row again and puts the merchant back in the hidden list", async () => {
    const { qc, writer } = setup((m, path) => (path.endsWith("/dismiss") ? ok(XCEL, true) : path.endsWith("/restore") ? BOOM : { status: 200, body: withoutXcel() }));
    await writer.dismiss(XCEL);
    await tick();
    const r = await writer.restore(XCEL);
    expect(r.ok).toBe(false);
    expect(ids(qc)).not.toContain(XCEL);
    expect(hidden(qc)).toEqual(["Venmo", "Xcel Energy", "YMCA"]);
  });

  it("a failed Bring back of a merchant hidden elsewhere keeps it hidden", async () => {
    const { qc, writer } = setup(() => BOOM);
    const r = await writer.restore("s_sampleVenmo0000");
    expect(r.ok).toBe(false);
    expect(hidden(qc)).toEqual(["Venmo", "YMCA"]);
    expect(ids(qc)).toEqual(SAMPLE.items.map((i) => i.id));
  });

  it("a 404 (the series was re-keyed or is gone) rolls back and refetches the list", async () => {
    const { sent, writer } = setup((m) => (m === "POST" ? NOT_FOUND : { status: 200, body: SAMPLE }));
    const r = await writer.dismiss(XCEL);
    expect(r.ok).toBe(false);
    if (!r.ok) expect(r.error.kind).toBe("not_found");
    await tick();
    expect(gets(sent)).toBe(1);
  });

  it("a list fetched while a write is in flight keeps the cache; the list refetches once the write lands", async () => {
    const getGate = gate();
    const postGate = gate();
    let server: UpcomingList = structuredClone(SAMPLE);
    const { qc, sent, writer } = setup(async (m) => {
      if (m === "GET") {
        const answer = structuredClone(server);
        if (gets(sent) === 1) await getGate.p;
        return { status: 200, body: answer };
      }
      await postGate.p;
      server = withoutXcel();
      return ok(XCEL, true);
    });
    const refetch = qc.refetchQueries({ queryKey: upcomingKeys.list, exact: true });
    await tick();
    const dismiss = writer.dismiss(XCEL);
    getGate.open();
    await refetch;
    // The old answer (with Xcel) didn't overwrite the optimistic list.
    expect(ids(qc)).not.toContain(XCEL);
    postGate.open();
    expect((await dismiss).ok).toBe(true);
    await tick();
    await tick();
    expect(gets(sent)).toBe(2);
    expect(ids(qc)).not.toContain(XCEL);
    expect(hidden(qc)).toEqual(["Venmo", "Xcel Energy", "YMCA"]);
  });

  it("Undo after the server's list dropped the row puts it back where it was", async () => {
    const { qc, writer } = setup((m, path) => (path.endsWith("/dismiss") ? ok(XCEL, true) : path.endsWith("/restore") ? ok(XCEL, false) : { status: 200, body: withoutXcel() }));
    await writer.dismiss(XCEL);
    await tick();
    await tick();
    // The refetch after the dismiss: the server's list, without Xcel.
    expect(cached(qc)).toEqual(withoutXcel());
    const pending = writer.restore(XCEL);
    expect(ids(qc)[XCEL_INDEX]).toBe(XCEL);
    expect(hidden(qc)).toEqual(["Venmo", "YMCA"]);
    expect((await pending).ok).toBe(true);
  });

  it("Undo still reaches the server after the page that showed the list is gone", async () => {
    const { qc, sent, writer, unsubscribe } = setup((m, path) => (path.endsWith("/dismiss") ? ok(XCEL, true) : path.endsWith("/restore") ? ok(XCEL, false) : { status: 200, body: SAMPLE }));
    await writer.dismiss(XCEL);
    unsubscribe();
    qc.removeQueries({ queryKey: upcomingKeys.list, exact: true });
    const r = await writer.restore(XCEL);
    expect(r.ok).toBe(true);
    expect(sent.some((s) => s.method === "POST" && s.path === `/v1/upcoming/${XCEL}/restore`)).toBe(true);
    expect(qc.getQueryData(upcomingKeys.list)).toBeUndefined();
  });
});
