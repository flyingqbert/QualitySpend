"use client";

import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { useMutation } from "@tanstack/react-query";
import type { AppError } from "@/api/errors";
import type { AccountSettingResult, AccountSettingSave } from "@/data/accountSettingsQueue";
import { useQueueAccountSetting, type Account } from "@/data/connections";
import {
  alertFieldCommit,
  balanceAlertPrefill,
  balanceAlertSaveFailed,
  balanceAlertSavedCents,
  balanceAlertSheetItem,
  closingSaves,
  limitFieldCommit,
} from "@/display/balanceAlerts";
import { accountsCreditLimitHelp, canSetCreditLimit, formatMoney, moneyPlain } from "@/display";
import { Button, LabeledSwitch, ListCard, MoneyField, useToast } from "@/ui";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

/**
 * The account settings panel's balance alert and credit limit (design/balance-alerts/custom-amounts.md §3): one save
 * model for both typed fields (Enter, blur, the panel closing; no Save button), saved through the account's settings
 * queue (`useQueueAccountSetting`, shared `AccountSettingsQueue`). Android twin: AccountsViewModel's `commitAlertAmount`
 * / `commitCreditLimit` / `CloseAccountSettings`.
 */

type Field = "alert" | "limit";

interface SaveVars {
  id: string;
  save: AccountSettingSave;
  /** A save from an open field: a failure puts [text] back under it with the error (when it still shows the saved value). */
  field?: Field;
  text?: string;
  /** The queued save (queued before the mutation starts, so saves keep the order they were made in). */
  result: Promise<AccountSettingResult<AppError>>;
}

/** An open panel's fields: given a failed save's text and message, show them and say true; false sends it to a toast. */
const fieldSinks = new Map<string, (text: string, message: string) => boolean>();
const sinkKey = (id: string, field: Field) => `${id}:${field}`;

/**
 * Settings saves as one mutation whose **own** `onError` reports failures, so a save that fails after the panel closed
 * still says so on Accounts: an open field takes it as its error (the typed text back, `AppError.message`), else a toast
 * ("Couldn't save the alert. …"; a credit limit: the message alone).
 */
function useSettingSaves() {
  const queue = useQueueAccountSetting();
  const toast = useToast();
  const mutation = useMutation<void, AppError, SaveVars>({
    mutationFn: async (v) => {
      const r = await v.result;
      if (!r.ok) throw r.error;
    },
    // The request already went (or failed) in the queue: never parked waiting for "online".
    networkMode: "always",
    onError: (error, v) => {
      if (v.field && fieldSinks.get(sinkKey(v.id, v.field))?.(v.text ?? "", error.message)) return;
      toast.show({ message: v.save.type === "limit" ? error.message : balanceAlertSaveFailed(error.message) });
    },
  });
  return (id: string, save: AccountSettingSave, from?: { field: Field; text: string }) =>
    mutation.mutate({ id, save, ...from, result: queue(id, save) });
}

const ENTER = (commit: () => void) => (e: KeyboardEvent<HTMLInputElement>) => {
  if (e.key !== "Enter") return;
  e.preventDefault();
  commit();
};

/**
 * The state and saves of [a]'s alert amount and credit limit fields while its panel is open ([editable]: the owner's).
 * Typed text is null while a field shows the saved value. Unmounting is the panel closing: valid typed text saves (the
 * limit queued first, so the amount is checked against it; shared `saveClosingFields`), bad text is dropped and a toast
 * says what wasn't saved.
 */
export function useSettingsFields(a: Account, editable: boolean) {
  const save = useSettingSaves();
  const toast = useToast();
  const [limitText, setLimitText] = useState<string | null>(null);
  const [limitError, setLimitError] = useState<string | null>(null);
  const [alertText, setAlertText] = useState<string | null>(null);
  const [alertError, setAlertError] = useState<string | null>(null);
  // What the switch turns back on with: the amount it held when turned off in this panel (shared prefillCents).
  const [remembered, setRemembered] = useState<number | null>(null);
  // The switch turned on in this panel: the new field is announced once (custom-amounts.md §7).
  const [announce, setAnnounce] = useState(false);
  const hasLimit = editable && canSetCreditLimit(a);
  const item = editable ? balanceAlertSheetItem(a) : null;

  const typed = useRef({ limitText, alertText });
  typed.current = { limitText, alertText };
  useEffect(() => {
    const limitKey = sinkKey(a.id, "limit");
    const alertKey = sinkKey(a.id, "alert");
    fieldSinks.set(limitKey, (text, message) => {
      if (typed.current.limitText !== null) return false;
      typed.current = { ...typed.current, limitText: text };
      setLimitText(text);
      setLimitError(message);
      return true;
    });
    fieldSinks.set(alertKey, (text, message) => {
      if (typed.current.alertText !== null) return false;
      typed.current = { ...typed.current, alertText: text };
      setAlertText(text);
      setAlertError(message);
      return true;
    });
    return () => {
      fieldSinks.delete(limitKey);
      fieldSinks.delete(alertKey);
    };
  }, [a.id]);

  /** Enter, blur or Remove limit ([clear]) on the credit limit (shared `AccountSettingsFields.limit`). */
  const commitLimit = (clear = false) => {
    if (!hasLimit || (limitText === null && !clear)) return;
    const text = clear ? "" : limitText!;
    const c = limitFieldCommit(a, text);
    if (c.type === "invalid") return setLimitError(c.error);
    setLimitText(null);
    setLimitError(null);
    if (c.type === "save") save(a.id, { type: "limit", cents: c.cents }, { field: "limit", text });
  };

  /** Enter or blur on the alert amount (shared `AccountSettingsFields.alert`). */
  const commitAlert = () => {
    if (alertText === null || item?.type !== "control") return;
    const c = alertFieldCommit(a, alertText);
    if (c.type === "invalid") return setAlertError(c.error);
    setAlertText(null);
    setAlertError(null);
    if (c.type === "save" && c.cents !== null) save(a.id, { type: "alertAmount", kind: item.kind, cents: c.cents }, { field: "alert", text: alertText });
  };

  /** The switch: on saves the pre-fill, off the clear (and remembers the amount for turning it back on). */
  const setSwitch = (on: boolean) => {
    if (item?.type !== "control" || item.on === on) return;
    const cents = on ? balanceAlertPrefill(a, item.kind, remembered) : null;
    if (on && cents === null) return;
    setAlertText(null);
    setAlertError(null);
    setAnnounce(on);
    if (!on) setRemembered(balanceAlertSavedCents(a, item.kind));
    save(a.id, cents === null ? { type: "alertOff", kind: item.kind } : { type: "alertOn", kind: item.kind, cents });
  };

  // The panel closing (this unmounting) blurs every field: shared saveClosingFields' order (limit, then amount).
  const closing = () => {
    const { saves, notSaved } = closingSaves(a, hasLimit ? limitText : null, alertText, item);
    for (const s of saves) save(a.id, s);
    if (notSaved.length > 0) toast.show({ message: notSaved.join(" ") });
  };
  const closingRef = useRef(closing);
  closingRef.current = closing;
  useEffect(() => () => closingRef.current(), []);

  const savedLimit = a.manualCreditLimitCents === null ? "" : moneyPlain(a.manualCreditLimitCents);
  return {
    limit: hasLimit
      ? {
          account: a,
          text: limitText ?? savedLimit,
          error: limitError,
          canRemove: a.manualCreditLimitCents !== null,
          onType: (t: string) => {
            setLimitText(t);
            setLimitError(null);
          },
          onCommit: () => commitLimit(),
          onRemove: () => commitLimit(true),
        }
      : null,
    alert:
      item === null
        ? null
        : {
            item,
            text: item.type === "control" ? (alertText ?? item.fieldText) : "",
            error: alertError,
            announce,
            onSwitch: setSwitch,
            onType: (t: string) => {
              setAlertText(t);
              setAlertError(null);
            },
            onCommit: commitAlert,
          },
  };
}

export type LimitFieldProps = NonNullable<ReturnType<typeof useSettingsFields>["limit"]>;
export type AlertFieldProps = NonNullable<ReturnType<typeof useSettingsFields>["alert"]>;

/** A typed-in limit (more than $0) replaces what the bank reports; Remove limit (or clearing the field) goes back to it. */
export function CreditLimitField({ account: a, text, error, canRemove, onType, onCommit, onRemove }: LimitFieldProps) {
  const bankLimit = a.creditLimitCents === null ? null : formatMoney(a.creditLimitCents);
  return (
    <div className={styles.limit}>
      <MoneyField
        label={ACCOUNTS.creditLimit}
        value={text}
        onValueChange={onType}
        onBlur={onCommit}
        onKeyDown={ENTER(onCommit)}
        enterKeyHint="done"
        placeholder={bankLimit?.replace(/^\$/, "") ?? ACCOUNTS.creditLimitPlaceholder}
        description={accountsCreditLimitHelp(bankLimit)}
        error={error ?? undefined}
      />
      {canRemove ? (
        <div className={styles.limitActions}>
          {/* Blur commits the field first (mousedown), then this removes the limit: the queue keeps that order. */}
          <Button variant="text" muted onClick={onRemove}>
            {ACCOUNTS.removeLimit}
          </Button>
        </div>
      ) : null}
    </div>
  );
}

/**
 * The Near-limit / Low balance switch (one stop; Paused is in its description, read once) and, while on, the amount
 * field and the help lines; or a card's no-limit helper line.
 */
export function BalanceAlertItem({ item, text, error, announce, onSwitch, onType, onCommit }: AlertFieldProps) {
  if (item.type === "helper") return <p className={styles.caption}>{item.text}</p>;
  return (
    <div className={styles.alert}>
      <ListCard>
        <div className={styles.switchRow}>
          <LabeledSwitch label={item.title} description={item.description} checked={item.on} onCheckedChange={onSwitch} />
        </div>
      </ListCard>
      {item.on ? (
        <MoneyField
          label={item.fieldLabel}
          value={text}
          onValueChange={onType}
          onBlur={onCommit}
          onKeyDown={ENTER(onCommit)}
          enterKeyHint="done"
          placeholder={item.placeholder}
          // Paused keeps a plain border: the switch says why.
          error={error ?? undefined}
        />
      ) : null}
      {/* Focus stays on the switch; the field that just appeared is announced politely. */}
      <p className="visually-hidden" aria-live="polite">
        {item.on && announce ? `${item.fieldLabel}, $${text}` : ""}
      </p>
      {item.help.length > 0 ? (
        <div className={styles.alertHelp}>
          {item.help.map((h) => (
            <p key={h} className={styles.caption}>
              {h}
            </p>
          ))}
        </div>
      ) : null}
    </div>
  );
}
