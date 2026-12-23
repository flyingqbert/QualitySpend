import { describe, expect, it } from "vitest";
import { fromCode, OFFLINE } from "@/api/errors";
import { overviewSyncOutcome } from "@/display";
import { syncConnections } from "./overview";

const bank = (id: string, status: string, name: string) => ({ id, status, institutionName: name, accounts: [] });
const conns = [bank("a", "connected", "BCU"), bank("b", "connected", "Checking"), bank("c", "needs_reauth", "Savings")];
const ok = (added: number) => ({ ok: true as const, value: { added, modified: 1, removed: 0 } });
const SERVER = fromCode(500, null, null);

describe("syncConnections (Sync now)", () => {
  it("adds up every connected bank and skips one that needs re-auth", async () => {
    const seen: string[] = [];
    const o = await syncConnections(conns, async (id) => {
      seen.push(id);
      return ok(2);
    });
    expect(seen).toEqual(["a", "b"]);
    expect(o.totals).toEqual({ added: 4, modified: 2, removed: 0, refreshing: false });
    expect(o.failed).toEqual([]);
    expect(o.reauth.map((c) => c.id)).toEqual(["c"]);
    expect(overviewSyncOutcome(o)).toBe("4 new transactions.");
  });

  it("a re-auth answer alone isn't an error", async () => {
    const o = await syncConnections(conns, async (id) => (id === "a" ? { ok: false, error: fromCode(409, "needs_reauth", null) } : ok(1)));
    expect(o.totals.added).toBe(1);
    expect(o.failed).toEqual([]);
    expect(o.reauth.map((c) => c.id)).toEqual(["a", "c"]);
    expect(overviewSyncOutcome(o)).toBe("1 new transaction.");
  });

  it("re-auth first, then offline: reports offline (not 'synced')", async () => {
    await expect(
      syncConnections(conns, async (id) => ({ ok: false, error: id === "a" ? fromCode(409, "needs_reauth", null) : OFFLINE })),
    ).rejects.toBe(OFFLINE);
  });

  it("one bank fails: keeps the other bank's totals and names the one that failed", async () => {
    const o = await syncConnections(conns, async (id) => (id === "a" ? ok(3) : { ok: false, error: SERVER }));
    expect(o.totals).toEqual({ added: 3, modified: 1, removed: 0, refreshing: false });
    expect(o.synced.map((c) => c.id)).toEqual(["a"]);
    expect(o.failed.map((f) => f.connection.id)).toEqual(["b"]);
    expect(overviewSyncOutcome(o)).toBe("Synced 3 new from BCU, but Checking failed: Couldn't load. Try again.");
  });

  it("offline first, then success: the second bank's totals still count", async () => {
    const o = await syncConnections(conns, async (id) => (id === "a" ? { ok: false, error: OFFLINE } : ok(2)));
    expect(o.totals.added).toBe(2);
    expect(overviewSyncOutcome(o)).toBe("Synced 2 new from Checking, but BCU failed: You're offline. Try again.");
  });

  it("two non-re-auth errors and nothing synced: throws the first", async () => {
    await expect(syncConnections(conns, async (id) => ({ ok: false, error: id === "a" ? OFFLINE : SERVER }))).rejects.toBe(OFFLINE);
  });

  it("two non-re-auth errors beside one success: names both, with the first one's message", async () => {
    const three = [bank("a", "connected", "BCU"), bank("b", "connected", "Checking"), bank("d", "connected", "Amex")];
    const o = await syncConnections(three, async (id) => (id === "a" ? ok(0) : { ok: false, error: id === "b" ? SERVER : OFFLINE }));
    expect(overviewSyncOutcome(o)).toBe("Nothing new from BCU, but Checking and Amex failed: Couldn't load. Try again.");
  });

  it("every bank needs re-auth: says so, not 'Up to date'", async () => {
    const one = await syncConnections([bank("c", "needs_reauth", "Savings")], async () => ok(1));
    expect(overviewSyncOutcome(one)).toBe("Savings needs reconnecting");
    const two = await syncConnections([bank("a", "connected", "BCU"), bank("c", "needs_reauth", "Savings")], async () => ({
      ok: false,
      error: fromCode(409, "needs_reauth", null),
    }));
    expect(overviewSyncOutcome(two)).toBe("2 banks need reconnecting");
  });

  it("doesn't silently skip a bank whose status isn't connected or needs_reauth", async () => {
    const seen: string[] = [];
    const o = await syncConnections([bank("x", "pending_expiration", "BCU")], async (id) => {
      seen.push(id);
      return ok(1);
    });
    expect(seen).toEqual(["x"]);
    expect(o.totals.added).toBe(1);
  });
});
