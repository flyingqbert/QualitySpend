/**
 * Golden parity for balance alerts (design/balance-alerts P4): src/display/balanceAlerts.ts equals `:shared`
 * `BalanceAlertDisplay` / `BalanceAlertLevels` (test/golden/balance-alerts.json, from BalanceAlertsGolden.kt).
 */
import { describe, expect, it } from "vitest";
import {
  BALANCE_ALERT_WORDS,
  CREDIT_ALERT_CHOICES,
  LOW_BALANCE_CHOICES,
  balanceAlertIsNoChange,
  balanceAlertList,
  balanceAlertListKind,
  balanceAlertSaveFailed,
  balanceAlertSheetItem,
  type BalanceAlertAccountLike,
  type BalanceAlertKind,
} from "@/display/balanceAlerts";
import golden from "./golden/balance-alerts.json";

describe("words and levels", () => {
  it("match BalanceAlertDisplay and BalanceAlertLevels", () => {
    expect(BALANCE_ALERT_WORDS.saveFailed).toBe(golden.words.saveFailedTitle);
    expect(balanceAlertSaveFailed("You're offline.")).toBe(golden.words.saveFailed);
    expect(BALANCE_ALERT_WORDS.change).toBe(golden.words.change);
    expect(BALANCE_ALERT_WORDS.off).toBe(golden.words.off);
    expect(CREDIT_ALERT_CHOICES).toEqual(golden.creditChoices);
    expect(LOW_BALANCE_CHOICES).toEqual(golden.lowChoices);
  });
});

describe.each(golden.cases)("$name", (c) => {
  const a = c.account as BalanceAlertAccountLike;
  it("sheet item", () => expect(balanceAlertSheetItem(a)).toEqual(c.item));
  it("list kind (owner, member)", () => {
    expect(balanceAlertListKind(a, true)).toBe(c.listKind);
    expect(balanceAlertListKind(a, false)).toBe(c.listKindMember);
  });
  it("level list", () => {
    const kind = balanceAlertListKind(a, true);
    expect(kind === null ? null : balanceAlertList(a, kind)).toEqual(c.list);
  });
  it("no-change picks", () => {
    const kind = balanceAlertListKind(a, true) as BalanceAlertKind | null;
    for (const n of c.noChange) expect(balanceAlertIsNoChange(a, kind!, n.value)).toBe(n.noChange);
  });
});
