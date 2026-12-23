/**
 * Golden parity for Accounts (PLAN §8): the TypeScript ports of the `:shared` words the Accounts screen shows (connection
 * cards, balance rows, the Free to spend breakdown, AccountsDisplay) equal what `:shared` produces
 * (test/golden/accounts.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  ACCOUNT_GROUPS,
  accountsVersionText,
  ACCOUNTS_COLLAPSED_GROUPS_KEY,
  accountGroup,
  accountGroups,
  accountsGroupCount,
  ACCOUNTS_FIXED,
  ACCOUNTS_LAST_ACCOUNT_LOCKED,
  ACCOUNTS_LIMIT_INVALID,
  ACCOUNTS_SYNC_FIX,
  accountsActiveSummary,
  accountsCreditLimitHelp,
  accountsCreditUsedLabel,
  accountsFixLabel,
  accountsLinked,
  accountsManageLabel,
  accountsShowLabel,
  accountsSyncLabel,
  balanceDisplay,
  bankLogo,
  canSetCreditLimit,
  connectionDetail,
  connectionSourceText,
  connectionTitle,
  formatMoney,
  HIDDEN_AMOUNTS,
  amountVisibility,
  setAsideBreakdown,
  togglePeek,
  BANKS_EXPANDED_KEY,
  BANKS_SCREENS,
  banksAttention,
  banksSummary,
  banksTitle,
  sortConnections,
} from "@/display";
import { sortConnections as dataSortConnections } from "@/data/connections";
import golden from "./golden/accounts.json";
import connections from "./fixtures/connections.json";
import overview from "./fixtures/overview-2026-11.json";

describe("connection cards", () => {
  it.each(golden.connections)("$connection.id", (c) => {
    expect(connectionTitle(c.connection)).toBe(c.title);
    expect(connectionSourceText(c.connection)).toBe(c.sourceText);
    expect(connectionDetail(c.connection, golden.now)).toBe(c.detail);
    expect(accountsSyncLabel(c.title)).toBe(c.syncLabel);
    expect(accountsFixLabel(c.title)).toBe(c.fixLabel);
    expect(bankLogo(c.connection)).toEqual(c.bankLogo);
  });
  it("Overview's fixture has the same accounts (one source for set aside and Free to spend)", () => {
    expect(overview.connections).toEqual(connections);
  });
  it("the fixture is the first cases", () => {
    expect(connections).toEqual(golden.connections.slice(0, connections.length).map((c) => c.connection));
  });
});

describe("balance rows and the breakdown", () => {
  it.each(golden.accounts)("$account.id", (c) => {
    const d = balanceDisplay(c.account, "shown");
    expect(d.title).toBe(c.title);
    expect(d.typeLabel).toBe(c.typeLabel);
    expect(d.typeLine).toBe(c.typeLine);
    expect(d.balanceText).toBe(c.balanceText);
    expect(d.detailText).toBe(c.detailText);
    if (c.creditUsed === null) expect(d.creditUsed).toBeNull();
    else expect(d.creditUsed).toBeCloseTo(c.creditUsed, 5);
    expect(d.overLimit).toBe(c.overLimit);
    expect(d.accessibilityLabel).toBe(c.accessibilityLabel);
    expect(d.notInOverview).toBe(c.notInOverview);
    expect(d.setAsideText).toBe(c.setAsideText);
    expect(d.freeOver).toBe(c.freeOver);
    expect(canSetCreditLimit(c.account)).toBe(c.canSetLimit);
    expect(accountsShowLabel(d.title)).toBe(c.showLabel);
    expect(accountsCreditUsedLabel(d.title)).toBe(c.creditUsedLabel);
    const bank = c.account.creditLimitCents;
    expect(accountsCreditLimitHelp(bank === null ? null : formatMoney(bank))).toBe(c.creditLimitHelp);
    expect(setAsideBreakdown(c.account, "shown")).toEqual(c.breakdown);
  });
  // Hide balances: the same rows and breakdowns through AmountVisibility.Hidden.
  it.each(golden.accounts)("hidden: $account.id", (c) => {
    const d = balanceDisplay(c.account, "hidden");
    const h = c.hidden;
    expect(d.balanceText).toBe(h.balanceText);
    expect(d.detailText).toBe(h.detailText);
    if (h.creditUsed === null) expect(d.creditUsed).toBeNull();
    else expect(d.creditUsed).toBeCloseTo(h.creditUsed, 5);
    expect(d.overLimit).toBe(h.overLimit);
    expect(d.freeOver).toBe(h.freeOver);
    expect(d.accessibilityLabel).toBe(h.accessibilityLabel);
    expect(d.setAsideText).toBe(h.setAsideText);
    const b = setAsideBreakdown(c.account, "hidden");
    expect(b).toEqual(h.breakdown);
    // Nothing shown has an amount; nothing said has one or a bullet beyond the account mask ("••4417").
    const shown = [d.balanceText, d.detailText, d.setAsideText, b?.freeText, b?.overText, ...(b?.lines.map((l) => l.amountText) ?? [])];
    for (const t of shown) if (t) expect(t).not.toMatch(/\$\d/);
    for (const t of [d.accessibilityLabel.replace(d.title, ""), b?.accessibilityText ?? ""]) {
      expect(t).not.toMatch(/\$\d/);
      expect(t).not.toContain("•");
    }
  });
  it("HIDDEN_AMOUNTS equals :shared HiddenAmounts", () => expect(HIDDEN_AMOUNTS).toEqual(golden.hiddenAmounts));
  it.each(golden.hiddenVisibility.visibility)("visibility(pref $pref, peeking $peeking) is $visibility", (c) =>
    expect(amountVisibility(c.pref, c.peeking)).toBe(c.visibility),
  );
  it.each(golden.hiddenVisibility.togglePeek)("togglePeek($peeking, $group) is $next", (c) => expect(togglePeek(c.peeking, c.group)).toBe(c.next));
  it("words the server's Free to spend and breakdown as sent, never recomputed", () => {
    const sample = connections[1]!.accounts[0]!;
    const shifted = { ...sample, freeToSpendCents: 12_345, breakdown: sample.breakdown!.map((l) => ({ ...l, amountCents: l.amountCents + 1 })) };
    expect(balanceDisplay(shifted, "shown").detailText).toBe("$123.45 free to spend");
    const b = setAsideBreakdown(shifted, "shown")!;
    expect(b.freeText).toBe("$123.45");
    expect(b.lines[0]!.amountText).toBe(formatMoney(sample.breakdown![0]!.amountCents + 1));
    expect(setAsideBreakdown({ ...sample, breakdown: null }, "shown")).toBeNull();
  });
  it("covers a breakdown below $0 and one without a balance", () => {
    expect(golden.accounts.some((a) => a.breakdown?.over)).toBe(true);
    expect(golden.accounts.some((a) => a.breakdown?.freeText === "Not reported yet")).toBe(true);
  });
});

describe("AccountsDisplay", () => {
  it("constants", () => {
    expect(ACCOUNTS_FIXED).toBe(golden.words.fixed);
    expect(ACCOUNTS_SYNC_FIX).toBe(golden.words.syncFix);
    expect(ACCOUNTS_LIMIT_INVALID).toBe(golden.words.limitInvalid);
    expect(ACCOUNTS_LAST_ACCOUNT_LOCKED).toBe(golden.words.lastAccountLocked);
  });
  it.each(golden.words.linked)("linked $institutionName", (c) => expect(accountsLinked(c.institutionName)).toBe(c.text));
  it.each(golden.words.active)("$active of $total", (c) => {
    expect(accountsActiveSummary(c.active, c.total)).toBe(c.summary);
    expect(accountsManageLabel(c.active, c.total)).toBe(c.manageLabel);
  });
});

describe("account groups", () => {
  it("order, titles and the pref key", () => {
    expect(ACCOUNT_GROUPS.map((g) => ({ key: g.key, title: g.title }))).toEqual(golden.groups.order);
    expect(ACCOUNTS_COLLAPSED_GROUPS_KEY).toBe(golden.groups.collapsedPrefKey);
  });
  it.each(golden.groups.types)("$type / $subtype is $group", (c) => expect(accountGroup(c)).toBe(c.group));
  it.each(golden.groups.counts)("$n", (c) => expect(accountsGroupCount(c.n)).toBe(c.text));
  it("groups in screen order and shows no headings for one group", () => {
    const a = (id: string, type: string, subtype: string | null) => ({ id, type, subtype });
    const g = accountGroups([a("chk", "depository", "checking"), a("visa", "credit", "credit card"), a("sav", "depository", "savings")], (x) => x)!;
    expect(g.map((s) => [s.key, s.items.map((i) => i.id), s.countText])).toEqual([
      ["cards_loans", ["visa"], "1 account"],
      ["checking_savings", ["chk", "sav"], "2 accounts"],
    ]);
    expect(accountGroups([a("chk", "depository", "checking")], (x) => x)).toBeNull();
  });
});

describe("bank logos", () => {
  // Every field (url, tile, hairline) for edge brand colors: none, black, white, lowercase, near-white, odd rounding, malformed, no logo.
  it.each(golden.bankLogos)("$logoUrl / $brandColor", (c) => expect(bankLogo(c)).toEqual(c.bankLogo));
  it("covers no logo, a hairline plate and a tinted plate", () => {
    expect(golden.bankLogos.some((c) => c.bankLogo === null)).toBe(true);
    expect(golden.bankLogos.some((c) => c.bankLogo?.hairline)).toBe(true);
    expect(golden.bankLogos.some((c) => c.bankLogo && !c.bankLogo.hairline)).toBe(true);
  });
  it("an old payload without the logo fields: no logo", () => expect(bankLogo({})).toBeNull());
});

describe("connected banks summary", () => {
  const b = golden.banksSummary;
  it("pref key and screen ids", () => {
    expect(BANKS_EXPANDED_KEY).toBe(b.expandedPrefKey);
    expect([...BANKS_SCREENS]).toEqual(b.screens);
  });
  it.each(b.titles)("banksTitle($n)", (c) => expect(banksTitle(c.n)).toBe(c.text));
  it.each(b.attention)("banksAttention($k, $n)", (c) => expect(banksAttention(c.k, c.n)).toBe(c.text));
  // Every field of every case, in the server's order and reversed (banksSummary sorts on its own).
  it.each(b.cases)("$name", (c) => {
    const conns = c.connections;
    const s = banksSummary(conns, c.canManageBanks, c.syncing, golden.now);
    // The golden's pinned entries leave the logo out: it's `bankLogo` of that bank (tested above).
    // `showSyncAll` isn't exported to the golden (`WebGolden.kt`): it's "any bank Connected", checked here and in test/honest-sync.test.ts.
    const { showSyncAll, ...rest } = s ?? { showSyncAll: false };
    expect(s && { ...rest, pinned: s.pinned.map((p) => ({ id: p.id, title: p.title, fixLabel: p.fixLabel })) }).toEqual(c.summary);
    if (s) expect(showSyncAll).toBe(conns.some((x) => x.status !== "needs_reauth"));
    for (const p of s?.pinned ?? []) expect(p.logo).toEqual(bankLogo(conns.find((x) => x.id === p.id)!));
    expect(banksSummary([...conns].reverse(), c.canManageBanks, c.syncing, golden.now)?.pinned.length).toBe(c.summary?.pinned.length);
  });
  it("pinned rows carry their bank's logo (and none for a bank without one)", () => {
    const all = b.cases.find((x) => x.name === "all re-auth")!;
    const logos = banksSummary(all.connections, true, false, golden.now)!.pinned.map((p) => p.logo?.url ?? null);
    expect(logos).toEqual(all.connections.map((c) => c.logoUrl));
    expect(logos).toContain(null);
  });
  it("sortConnections: re-auth first, then the server's order; the data layer uses the same rule", () => {
    const list = [
      { id: "a", status: "connected" },
      { id: "b", status: "needs_reauth" },
      { id: "c", status: "connected" },
      { id: "d", status: "needs_reauth" },
    ];
    expect(sortConnections(list).map((c) => c.id)).toEqual(["b", "d", "a", "c"]);
    expect(dataSortConnections).toBe(sortConnections);
  });
});

describe("version line", () => {
  it("names the version and the commit, like AccountsDisplay.versionText", () => {
    expect(accountsVersionText("0.1.0+02754a6")).toBe("Version 0.1.0 (02754a6)");
    expect(accountsVersionText("0.1.0")).toBe("Version 0.1.0");
  });
});
