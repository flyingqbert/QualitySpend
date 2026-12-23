import { describe, expect, it } from "vitest";
import golden from "./golden/accounts.json";
import {
  ACCOUNTS_SYNC_ALL,
  ACCOUNTS_SYNC_ALL_LOADING,
  banksSummary,
  connectionDetail,
  connectionSyncDetail,
  OVERVIEW_SYNC_CHECKING_BANK,
  overviewSyncOutcome,
  overviewSyncOutcomeText,
  overviewSyncResult,
} from "@/display";
import { syncConnections } from "@/data/overview";

/**
 * "Honest sync" ports the golden doesn't export yet (bankCheckedAt, showSyncAll, refreshing): mirrors of the cases in
 * `:shared` DisplayTest, AccountsDisplayTest and OverviewDisplayTest.
 */
const now = new Date("2026-11-20T15:00:00Z");
const ago = (h: number, m = 0) => new Date(now.getTime() - (h * 60 + m) * 60_000).toISOString();
const bank = (id: string, status = "connected", extra: { bankCheckedAt?: string | null; historyPending?: boolean } = {}) => ({
  id,
  institutionName: id,
  status,
  lastSyncedAt: ago(0, 5),
  historyPending: false,
  accounts: [{ name: `${id} card` }],
  logoUrl: null,
  brandColor: null,
  ...extra,
});

describe("bankCheckedAt (when Plaid last checked the bank)", () => {
  it("wins over our own sync time on a row and its card", () => {
    const checked = bank("bcu", "connected", { bankCheckedAt: ago(13) });
    expect(connectionSyncDetail(checked, now)).toBe("updated 13 hours ago");
    expect(connectionDetail(checked, now)).toBe("Bank checked 13 hours ago · updates arrive automatically");
    expect(connectionSyncDetail({ ...checked, historyPending: true }, now)).toBe("syncing history…");
    expect(connectionSyncDetail({ ...checked, status: "needs_reauth" }, now)).toBe("syncing paused");
  });

  it("absent or null: the old sync wording", () => {
    expect(connectionSyncDetail(bank("bcu"), now)).toBe("synced 5 min ago");
    expect(connectionDetail(bank("bcu", "connected", { bankCheckedAt: null }), now)).toBe("Last synced 5 min ago · updates arrive automatically");
  });

  it("banks summary: the oldest Plaid check once every Connected bank has one", () => {
    const a = bank("a", "connected", { bankCheckedAt: ago(2) });
    const b = bank("b", "connected", { bankCheckedAt: ago(13) });
    expect(banksSummary([a, b], true, false, now)!.detail).toBe("updated 13 hours ago");
    expect(banksSummary([a, b], true, false, now)!.accessibilityLabel).toBe("2 banks connected. Connected, updated 13 hours ago");
    expect(banksSummary([a, bank("c")], true, false, now)!.detail).toBe("synced 5 min ago");
    expect(banksSummary([a, { ...b, status: "needs_reauth" }], true, false, now)!.detail).toBe("updated 2 hours ago");
  });
});

describe("Sync all banks", () => {
  it("shows while any bank is Connected, owners and members alike", () => {
    expect(banksSummary([bank("a"), bank("b")], true, false, now)!.showSyncAll).toBe(true);
    expect(banksSummary([bank("a"), bank("b", "needs_reauth")], false, false, now)!.showSyncAll).toBe(true);
    expect(banksSummary([bank("a", "needs_reauth"), bank("b", "needs_reauth")], true, false, now)!.showSyncAll).toBe(false);
    const allReauth = golden.banksSummary.cases.find((c) => c.name === "all re-auth")!;
    expect(banksSummary(allReauth.connections, true, false, golden.now)!.showSyncAll).toBe(false);
  });

  it("wording", () => {
    expect(ACCOUNTS_SYNC_ALL).toBe("Sync all banks");
    expect(ACCOUNTS_SYNC_ALL_LOADING).toBe("Syncing all banks…");
  });
});

describe("refreshing (the server asked Plaid to check the bank)", () => {
  it("nothing new while checking: says so; something new: the count", () => {
    expect(overviewSyncResult(0, true)).toBe(OVERVIEW_SYNC_CHECKING_BANK);
    expect(OVERVIEW_SYNC_CHECKING_BANK).toBe("Nothing new yet. Asked the bank to check again; sync again in a few minutes.");
    expect(overviewSyncResult(0)).toBe("Up to date. No new transactions.");
    expect(overviewSyncResult(2, true)).toBe("2 new transactions.");
    expect(overviewSyncOutcomeText(0, ["BCU"], [], null, [], true)).toBe(OVERVIEW_SYNC_CHECKING_BANK);
  });

  it("sync-all ORs it across banks (and an old answer without it counts as false)", async () => {
    const conns = [bank("a"), bank("b"), bank("c", "needs_reauth")];
    const o = await syncConnections(conns, async (id) => ({
      ok: true as const,
      value: id === "b" ? { added: 0, modified: 0, removed: 0, refreshing: true } : { added: 0, modified: 0, removed: 0 },
    }));
    expect(o.totals.refreshing).toBe(true);
    expect(overviewSyncOutcome(o)).toBe(OVERVIEW_SYNC_CHECKING_BANK);
    const none = await syncConnections(conns, async () => ({ ok: true as const, value: { added: 0, modified: 0, removed: 0, refreshing: false } }));
    expect(none.totals.refreshing).toBe(false);
    expect(overviewSyncOutcome(none)).toBe("Up to date. No new transactions.");
  });
});
