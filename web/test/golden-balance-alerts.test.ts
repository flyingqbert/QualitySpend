/**
 * Golden parity for balance alerts (design/balance-alerts/custom-amounts.md): src/display/balanceAlerts.ts equals
 * `:shared` `BalanceAlertDisplay` / `BalanceAlertLevels` / `BalanceAlertInput` / `AccountSettingsFields`, and
 * src/data/accountSettingsQueue.ts replays `AccountSettingsQueue`'s scenarios step for step (test/golden/balance-alerts.json,
 * from BalanceAlertsGolden.kt).
 */
import { describe, expect, it } from "vitest";
import { AccountSettingsQueue, settingBody, type AccountSettingBody, type AccountSettingSave, type AccountSettingValues } from "@/data/accountSettingsQueue";
import {
  alertFieldCommit,
  BALANCE_ALERT_WORDS,
  closingSaves,
  limitFieldCommit,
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
  it("field commits (Enter, blur, close)", () => {
    for (const f of c.alertCommits) expect(alertFieldCommit(a, f.text), `alert ${JSON.stringify(f.text)}`).toEqual(f.commit);
    for (const f of c.limitCommits) expect(limitFieldCommit(a, f.text), `limit ${JSON.stringify(f.text)}`).toEqual(f.commit);
  });
});

interface InFlight {
  body: AccountSettingBody;
  resolve: (v: AccountSettingValues) => void;
  reject: (e: unknown) => void;
}

describe.each(golden.closeCommits)("closing: $name", (c) => {
  it("saves the limit first, the amount against it, and says what wasn't saved", () => {
    const a = c.account as BalanceAlertAccountLike;
    const r = closingSaves(a, c.limitText, c.alertText, balanceAlertSheetItem(a));
    expect(r.saves.map(settingBody)).toEqual(c.sent);
    expect(r.notSaved).toEqual(c.notSaved);
  });
});

const flush = () => new Promise((r) => setTimeout(r, 0));

describe.each(golden.queue)("settings queue: $name", (scenario) => {
  it("shows, sends and settles step for step", async () => {
    let screen = scenario.start as AccountSettingValues;
    let server = screen;
    const sent: AccountSettingBody[] = [];
    let inFlight: InFlight | null = null;
    const results: string[] = [];
    const queue = new AccountSettingsQueue<string>();
    const io = {
      send: (_id: string, body: AccountSettingBody) => {
        sent.push(body);
        return new Promise<AccountSettingValues>((resolve, reject) => void (inFlight = { body, resolve, reject }));
      },
      show: (_id: string, v: AccountSettingValues) => void (screen = v),
      error: () => "offline",
    };
    for (const [n, step] of scenario.steps.entries()) {
      const op = step.do as { op: "save"; save: AccountSettingSave } | { op: "respond"; ok: boolean };
      if (op.op === "save") {
        const i = results.push("pending") - 1;
        void queue.save("acc", screen, op.save, io).then((r) => void (results[i] = r.ok ? "ok" : "err"));
      } else if (inFlight) {
        const f: InFlight = inFlight;
        inFlight = null;
        if (op.ok) {
          server = serverApply(server, f.body);
          f.resolve(server);
        } else f.reject(new Error("offline"));
      }
      await flush();
      expect({ shown: screen, sent, results }, `step ${n}: ${JSON.stringify(op)}`).toEqual({ shown: step.shown, sent: step.sent, results: step.results });
    }
  });
});

function serverApply(v: AccountSettingValues, b: AccountSettingBody): AccountSettingValues {
  return {
    creditAlertLeftCents: b.clearCreditAlert ? null : (b.creditAlertLeftCents ?? v.creditAlertLeftCents),
    lowBalanceCents: b.clearLowBalance ? null : (b.lowBalanceCents ?? v.lowBalanceCents),
    manualCreditLimitCents: b.clearCreditLimit ? null : (b.creditLimitCents ?? v.manualCreditLimitCents),
  };
}
