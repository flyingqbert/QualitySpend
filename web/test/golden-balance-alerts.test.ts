/**
 * Golden parity for balance alerts (design/balance-alerts/custom-amounts.md): src/display/balanceAlerts.ts equals
 * `:shared` `BalanceAlertDisplay` / `BalanceAlertLevels` / `BalanceAlertInput` (test/golden/balance-alerts.json, from
 * BalanceAlertsGolden.kt).
 */
import { describe, expect, it } from "vitest";
import {
  BALANCE_ALERT_WORDS,
  balanceAlertPrefill,
  balanceAlertSaveFailed,
  balanceAlertSheetItem,
  defaultLeftCents,
  parseBalanceAlert,
  type BalanceAlertAccountLike,
} from "@/display/balanceAlerts";
import golden from "./golden/balance-alerts.json";

describe("words and defaults", () => {
  it("match BalanceAlertDisplay and BalanceAlertLevels", () => {
    expect(BALANCE_ALERT_WORDS.saveFailed).toBe(golden.words.saveFailedTitle);
    expect(balanceAlertSaveFailed("You're offline.")).toBe(golden.words.saveFailed);
    expect(BALANCE_ALERT_WORDS.amountNotSaved).toBe(golden.words.amountNotSaved);
    expect(BALANCE_ALERT_WORDS.limitNotSaved).toBe(golden.words.limitNotSaved);
    for (const d of golden.defaults) expect(defaultLeftCents(d.limitCents)).toBe(d.leftCents);
  });
});

describe.each(golden.cases)("$name", (c) => {
  const a = c.account as BalanceAlertAccountLike;
  it("sheet item", () => expect(balanceAlertSheetItem(a)).toEqual(c.item));
  it("pre-fill and parse", () => {
    const item = balanceAlertSheetItem(a);
    const kind = item?.type === "control" ? item.kind : null;
    if (kind === null || c.prefill === null) {
      expect(c.prefill).toBeNull();
      expect(c.parse).toEqual([]);
      return;
    }
    expect(balanceAlertPrefill(a, kind, null)).toBe(c.prefill.none);
    expect(balanceAlertPrefill(a, kind, 30_000)).toBe(c.prefill.remembered30000);
    expect(balanceAlertPrefill(a, kind, 900_000)).toBe(c.prefill.remembered900000);
    for (const p of c.parse) expect(parseBalanceAlert(a, kind, p.text)).toEqual("cents" in p ? { cents: p.cents } : { error: p.error });
  });
});
