/**
 * Golden parity for Accounts (PLAN §8): the TypeScript ports of the `:shared` words the Accounts screen shows (connection
 * cards, balance rows, the Free to spend breakdown, AccountsDisplay) equal what `:shared` produces
 * (test/golden/accounts.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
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
  canSetCreditLimit,
  connectionDetail,
  connectionSourceText,
  connectionTitle,
  formatMoney,
  setAsideBreakdown,
} from "@/display";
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
    const d = balanceDisplay(c.account);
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
    expect(setAsideBreakdown(c.account)).toEqual(c.breakdown);
  });
  it("words the server's Free to spend and breakdown as sent, never recomputed", () => {
    const sample = connections[1]!.accounts[0]!;
    const shifted = { ...sample, freeToSpendCents: 12_345, breakdown: sample.breakdown!.map((l) => ({ ...l, amountCents: l.amountCents + 1 })) };
    expect(balanceDisplay(shifted).detailText).toBe("$123.45 free to spend");
    const b = setAsideBreakdown(shifted)!;
    expect(b.freeText).toBe("$123.45");
    expect(b.lines[0]!.amountText).toBe(formatMoney(sample.breakdown![0]!.amountCents + 1));
    expect(setAsideBreakdown({ ...sample, breakdown: null })).toBeNull();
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
