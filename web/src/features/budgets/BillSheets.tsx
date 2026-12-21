"use client";

import { useEffect, useId, useRef, useState } from "react";
import type { AppError } from "@/api/errors";
import { useBillHistory, useBillsWriter, type AddedBillCard, type BillCard, type BillMonth } from "@/data/bills";
import { useLabels } from "@/data/transactions";
import {
  BILL_LABEL_MAX,
  BILLS_GUIDE_TITLE,
  BILLS_HINTS,
  billAddedText,
  billAmountCents,
  billAmountDraft,
  billAmountFieldLabel,
  billCardActions,
  billEditing,
  billIsPending,
  billLabelChoices,
  billLabelSaved,
  billNameInput,
  billRemoveHelp,
  billRemoveTitle,
  billRenameTitle,
  billSuggestedLabelName,
  billUntilText,
  type BillKind,
  type BillLabelChoices,
  type BillsHint,
} from "@/display";
import { Button, Icon, ListCard, MoneyField, NavigationRow, OptionGroup, OptionRow, Sheet, SkeletonList, TextField, useLargeText, useToast } from "@/ui";
import { BillChart } from "./BillChart";
import { BILLS } from "./strings";
import styles from "./Bills.module.css";

/** Every Bills sheet: [onClose] for any way of leaving it, [onCloseAutoFocus] where focus goes then (Bills.tsx decides). */
interface SheetEnds {
  onClose: () => void;
  onCloseAutoFocus: (event: Event) => void;
}

/** A label to give a card: one there is, or a name to make one from. */
export type LabelPick = { id: string; name: string } | { id: null; name: string };
/** Which label write is under way: "Creating…" or "Saving…". */
export type LabelSave = "creating" | "saving";

/** The server's words about a typed name, to show under the field; null when the error isn't about it. */
const nameProblem = (e: AppError): string | null => (e.kind === "duplicate_name" || (e.kind === "validation" && e.field === "name") ? e.message : null);

// ---------- Labels

/** The label list for [card] in [month], from the labels there are (refetched as it opens: family may have made one). */
function useLabelChoices(card: BillCard, month: BillMonth): { choices: BillLabelChoices; error: string | null } {
  const labels = useLabels();
  const { data, refetch } = labels;
  const had = useRef(data !== undefined);
  useEffect(() => {
    if (had.current) void refetch();
  }, [refetch]);
  const { labelId, labelName } = card;
  const list = data ?? [];
  // The card's label shows even before the label list has it.
  const all = labelId !== null && labelName !== null && !list.some((l) => l.id === labelId) ? [...list, { id: labelId, name: labelName }] : list;
  const sorted = [...all].sort((a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase()));
  return { choices: billLabelChoices(month, card.typeId, card.name, sorted), error: data ? null : (labels.error?.readMessage ?? null) };
}

/** The Create or Use button over the person's labels, then "New label…". One that fills in another card is "In use". */
function LabelChoices({ card, month, saving, offerNone = false, onPick, onNew }: { card: BillCard; month: BillMonth; saving: LabelSave | null; offerNone?: boolean; onPick: (label: LabelPick | null) => void; onNew: () => void }) {
  const now = useLabelChoices(card, month);
  const [picked, setPicked] = useState<string | null>(null);
  // While a pick is saved the card has the label already, which would take away the button that says "Saving…".
  const before = useRef(now.choices);
  useEffect(() => {
    if (saving === null) before.current = now.choices;
  });
  const { suggested, options } = saving === null ? now.choices : before.current;
  const pick = (label: LabelPick | null) => {
    if (saving !== null) return;
    setPicked(label?.id ?? null);
    onPick(label);
  };
  // The one on the button isn't offered twice.
  const rows = options.filter((o) => o.labelId !== suggested?.labelId);
  const on = (o: (typeof rows)[number]) => (saving === null ? o.current : o.labelId === picked);
  const title = suggested && rows.length ? BILLS.labelsHave : BILLS.label;
  return (
    <>
      {suggested ? (
        <div className={styles.labelButton}>
          <Button variant="primary" size="large" fullWidth loading={saving !== null} loadingText={saving === "saving" ? BILLS.saving : BILLS.creating} onClick={() => pick({ id: suggested.labelId, name: suggested.name })}>
            {suggested.button}
          </Button>
          {suggested.helper ? <p className={styles.small}>{suggested.helper}</p> : null}
        </div>
      ) : null}
      {now.error ? <p className={styles.small}>{now.error}</p> : null}
      <div className={styles.labelList}>
        {suggested && rows.length ? <h3 className={styles.smallHeading}>{BILLS.labelsHave}</h3> : null}
        <OptionGroup label={title}>
          {offerNone ? <OptionRow title={BILLS.noLabel} selected={saving === null && card.labelId === null} onSelect={() => pick(null)} /> : null}
          {rows.map((o) => (
            <OptionRow
              key={o.labelId}
              title={o.name}
              subtitle={o.subtitle ?? undefined}
              selected={on(o)}
              unavailable={o.inUse ? BILLS.labelInUse : undefined}
              accessibilityLabel={o.accessibilityText}
              onSelect={() => pick({ id: o.labelId, name: o.name })}
            />
          ))}
          <OptionRow title={BILLS.newLabel} icon="Plus" selected={false} onSelect={() => (saving === null ? onNew() : undefined)} />
        </OptionGroup>
      </div>
    </>
  );
}

function NewLabelSheet({ cardName, saving, onSave, onClose, onCloseAutoFocus }: { cardName: string; saving: boolean; onSave: (name: string) => void; onClose: () => void; onCloseAutoFocus?: (event: Event) => void }) {
  const [text, setText] = useState(() => billSuggestedLabelName(cardName));
  const form = useId();
  return (
    <Sheet
      open
      onOpenChange={(o) => (o ? undefined : onClose())}
      onCloseAutoFocus={onCloseAutoFocus}
      title={BILLS.newLabelTitle}
      footer={
        <Button type="submit" form={form} variant="primary" size="large" fullWidth disabled={text.trim() === ""} loading={saving} loadingText={BILLS.creating}>
          {BILLS.newLabelSave}
        </Button>
      }
    >
      <form
        id={form}
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          if (text.trim() && !saving) onSave(text.trim());
        }}
      >
        <TextField label={BILLS.newLabelField} value={text} onValueChange={setText} maxLength={BILL_LABEL_MAX} readOnly={saving} autoComplete="off" autoFocus enterKeyHint="done" />
      </form>
    </Sheet>
  );
}

/** Right after Add: pick the label that fills in the card. Choosing one saves it and closes the sheet; a failure leaves it open. */
export function SetupSheet({ card, month, result, saving, onPick, onClose, onCloseAutoFocus }: { card: BillCard; month: BillMonth; result: string; saving: LabelSave | null; onPick: (label: LabelPick) => void } & SheetEnds) {
  const [naming, setNaming] = useState(false);
  return (
    <Sheet
      open
      focusTitle
      onOpenChange={(o) => (o ? undefined : onClose())}
      onCloseAutoFocus={onCloseAutoFocus}
      title={card.name}
      subtitle={billAddedText(result)}
      footer={
        <Button size="large" fullWidth onClick={onClose}>
          {BILLS.notNow}
        </Button>
      }
    >
      <p className={styles.words}>{BILLS.setupHelp}</p>
      <LabelChoices card={card} month={month} saving={saving} onPick={(l) => (l ? onPick(l) : undefined)} onNew={() => setNaming(true)} />
      {naming ? <NewLabelSheet cardName={card.name} saving={saving !== null} onSave={(name) => onPick({ id: null, name })} onClose={() => setNaming(false)} /> : null}
    </Sheet>
  );
}

// ---------- The card

/** A longer name or label goes under its row's title instead of beside it. */
const MAX_TRAILING = 28;

/**
 * A card: its amount, its last 12 months, its name and label, and Remove. A removed card, opened from one of its months,
 * has neither of the last three. The name and the label each open a sheet over this one, so what's typed here stays.
 */
export function BillSheet({ card, month, locked, onRemove, onClose, onCloseAutoFocus }: { card: BillCard; month: BillMonth; locked: boolean; onRemove: () => void } & SheetEnds) {
  const history = useBillHistory(card.typeId, month.month);
  const [over, setOver] = useState<"rename" | "label" | "newLabel" | null>(null);
  const rows = useRef<HTMLDivElement>(null);
  // Its amount field comes with the add's answer, and shouldn't take focus then.
  const [wasPending] = useState(() => billIsPending(card.typeId));
  const { probeRef, large } = useLargeText();
  const actions = billCardActions(card, locked);
  const withholding = card.kind === "withholding";
  const payee = card.payee !== null && card.payee.toLowerCase() !== card.name.toLowerCase() ? BILLS.now(card.payee) : undefined;
  const value = (text: string) => (large || text.length > MAX_TRAILING ? { subtitle: text } : { trailing: text });
  // Back on the row it opened from, once nothing else is open over this sheet.
  const overNow = useRef(over);
  useEffect(() => {
    overNow.current = over;
  });
  const backTo = (row: 0 | 1) => (event: Event) => {
    event.preventDefault();
    if (overNow.current === null) rows.current?.querySelectorAll("button")[row]?.focus();
  };
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} onCloseAutoFocus={onCloseAutoFocus} title={card.name} subtitle={billUntilText(card) ?? payee}>
      <div className={styles.sheet}>
        <span ref={probeRef} className={styles.probe} aria-hidden="true" />
        {actions.amount ? <AmountForm card={card} month={month.month} locked={locked} focus={!wasPending} onDone={onClose} /> : null}
        {card.source === "label" ? (
          <p className={styles.posted}>
            <Icon name="CheckCircle" size={16} />
            <span>{card.labelName ? BILLS.posted(card.labelName) : BILLS.postedNoLabel}</span>
          </p>
        ) : null}
        {history.data ? (
          <BillChart history={history.data} cardName={card.name} />
        ) : billIsPending(card.typeId) ? null : history.error ? (
          <p className={styles.small}>{history.error.readMessage}</p>
        ) : (
          <SkeletonList rows={2} label={BILLS.loadingHistory} />
        )}
        {actions.nameAndLabel ? (
          <>
            <div ref={rows}>
              <ListCard>
                <NavigationRow title={BILLS.name} shortTitle icon="Edit" {...value(card.name)} onClick={() => setOver("rename")} />
                {/* Withholding is set by hand above. */}
                {withholding ? null : <NavigationRow title={BILLS.label} shortTitle icon="Tag" {...value(card.labelName ?? BILLS.noLabel)} onClick={() => setOver("label")} />}
              </ListCard>
            </div>
            {withholding ? null : <p className={styles.small}>{BILLS.labelHelp}</p>}
          </>
        ) : null}
        {actions.remove ? (
          <ListCard className={styles.remove}>
            <NavigationRow title={billRemoveTitle(month.month)} subtitle={billRemoveHelp(card.kind, month.month)} icon="Trash" showChevron={false} onClick={onRemove} />
          </ListCard>
        ) : null}
      </div>
      {over === "rename" ? <RenameSheet card={card} month={month.month} onClose={() => setOver(null)} onCloseAutoFocus={backTo(0)} /> : null}
      {over === "label" || over === "newLabel" ? (
        <LabelPicker card={card} month={month} naming={over === "newLabel"} onNaming={(on) => setOver(on ? "newLabel" : "label")} onClose={() => setOver(null)} onCloseAutoFocus={backTo(1)} />
      ) : null}
    </Sheet>
  );
}

/** This month's amount: withholding (the next month starts from it), or a bill until its labeled transaction posts and replaces it. */
function AmountForm({ card, month, locked, focus, onDone }: { card: BillCard; month: string; locked: boolean; focus: boolean; onDone: () => void }) {
  const writer = useBillsWriter();
  const toast = useToast();
  const { removable } = billEditing(card, locked);
  const [text, setText] = useState(() => billAmountDraft(card));
  const [error, setError] = useState(false);
  const [busy, setBusy] = useState<"saving" | "removing" | null>(null);
  const typed = useRef(text);
  // Saves (or with null removes) this month's amount; the card shows it at once, and the sheet closes once it's saved.
  const write = async (cents: number | null) => {
    if (busy) return;
    const sent = typed.current;
    setBusy(cents === null ? "removing" : "saving");
    const r = await writer.setAmount(card.typeId, month, cents);
    setBusy(null);
    if (!r.ok) toast.show({ message: r.error.message });
    // Something typed since isn't saved: the sheet stays open with it.
    else if (typed.current === sent) onDone();
  };
  const save = () => {
    const cents = billAmountCents(text);
    if (cents === null) setError(true);
    else void write(cents);
  };
  return (
    <form
      className={styles.amountForm}
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        save();
      }}
    >
      <MoneyField
        label={billAmountFieldLabel(month)}
        value={text}
        onValueChange={(t) => {
          typed.current = t;
          setText(t);
          setError(false);
        }}
        error={error ? BILLS.amountError : undefined}
        // Nothing typed for this month yet: the amount is what the sheet is for.
        autoFocus={focus && text === ""}
      />
      <Button type="submit" variant="primary" fullWidth loading={busy === "saving"} loadingText={BILLS.saving}>
        {BILLS.save}
      </Button>
      {removable ? (
        <Button variant="secondary" fullWidth disabled={busy === "saving"} loading={busy === "removing"} loadingText={BILLS.removing} onClick={() => void write(null)}>
          {BILLS.removeAmount}
        </Button>
      ) : null}
      <p className={styles.small}>{card.kind === "withholding" ? BILLS.amountHelp : card.labelName ? BILLS.payingHelp(card.labelName) : BILLS.payingHelpNoLabel}</p>
    </form>
  );
}

function RenameSheet({ card, month, onClose, onCloseAutoFocus }: { card: BillCard; month: string } & SheetEnds) {
  const writer = useBillsWriter();
  const toast = useToast();
  const [cardName] = useState(card.name);
  const [text, setText] = useState(cardName);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const form = useId();
  const open = useIsOpen();
  const save = async () => {
    if (saving) return;
    const name = billNameInput(text);
    if (name === null) return setError(BILLS.nameError);
    if (name === cardName) return onClose();
    setSaving(true);
    const r = await writer.rename(card.typeId, name, month);
    setSaving(false);
    if (r.ok) return open.current ? onClose() : undefined;
    const problem = open.current ? nameProblem(r.error) : null;
    if (problem) setError(problem);
    else toast.show({ message: r.error.message });
  };
  return (
    <Sheet
      open
      onOpenChange={(o) => (o ? undefined : onClose())}
      onCloseAutoFocus={onCloseAutoFocus}
      title={billRenameTitle(cardName)}
      footer={
        <Button type="submit" form={form} variant="primary" size="large" fullWidth loading={saving} loadingText={BILLS.saving}>
          {BILLS.save}
        </Button>
      }
    >
      <form
        id={form}
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <TextField
          label={BILLS.name}
          value={text}
          onValueChange={(t) => {
            setText(t);
            setError(null);
          }}
          error={error ?? undefined}
          readOnly={saving}
          autoComplete="off"
          autoFocus
          enterKeyHint="done"
        />
      </form>
    </Sheet>
  );
}

/** Whether the sheet is still there, for an answer that comes after it was closed. */
function useIsOpen() {
  const open = useRef(false);
  useEffect(() => {
    open.current = true;
    return () => {
      open.current = false;
    };
  }, []);
  return open;
}

/**
 * The card's label: the same choices as right after Add, with "None" first. A label there is shows on the card at once and
 * closes the list; a new one has no id to show yet, so its sheet stays open until it's made. "New label" takes the list's
 * place, and goes back to it.
 */
function LabelPicker({ card, month, naming, onNaming, onClose, onCloseAutoFocus }: { card: BillCard; month: BillMonth; naming: boolean; onNaming: (on: boolean) => void } & SheetEnds) {
  const writer = useBillsWriter();
  const toast = useToast();
  const [creating, setCreating] = useState(false);
  const open = useIsOpen();
  const pick = async (label: LabelPick | null) => {
    if (creating) return;
    const create = label !== null && label.id === null;
    if (create) setCreating(true);
    else {
      onClose();
      if ((label?.id ?? null) === card.labelId) return;
    }
    const r = await (label !== null && label.id === null ? writer.createLabel(card.typeId, label.name, month.month) : writer.setLabel(card.typeId, label, month.month));
    setCreating(false);
    if (!r.ok) return toast.show({ message: r.error.message });
    if (create && open.current) onClose();
    const text = billLabelSaved(r.value, { justAdded: false, created: create });
    if (text) toast.show({ message: text });
  };
  if (naming) return <NewLabelSheet cardName={card.name} saving={creating} onSave={(name) => void pick({ id: null, name })} onClose={() => onNaming(false)} onCloseAutoFocus={onCloseAutoFocus} />;
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} onCloseAutoFocus={onCloseAutoFocus} title={BILLS.labelFor(card.name)}>
      {card.labelName !== null ? <p className={styles.small}>{BILLS.labelChangeHelp}</p> : null}
      <LabelChoices card={card} month={month} saving={creating ? "creating" : null} offerNone onPick={(l) => void pick(l)} onNew={() => onNaming(true)} />
    </Sheet>
  );
}

// ---------- Adding

/** "Add a bill" (a name) and "Add withholding" (a name and this month's amount). [onStart]: the fields are fine and it's being sent. */
export function AddSheet({ kind, month, onStart, onAdded, onClose, onCloseAutoFocus }: { kind: BillKind; month: string; onStart: () => void; onAdded: (added: AddedBillCard) => void } & SheetEnds) {
  const writer = useBillsWriter();
  const toast = useToast();
  const withholding = kind === "withholding";
  const [name, setName] = useState("");
  const [nameError, setNameError] = useState<string | null>(null);
  const [amount, setAmount] = useState("");
  const [amountError, setAmountError] = useState(false);
  const [saving, setSaving] = useState(false);
  const fields = useRef<HTMLFormElement>(null);
  const form = useId();
  const open = useIsOpen();
  const focusField = (i: number) => fields.current?.querySelectorAll("input")[i]?.focus();
  const save = async () => {
    if (saving) return;
    const typed = billNameInput(name);
    const cents = withholding ? billAmountCents(amount) : null;
    const badAmount = withholding && cents === null;
    setNameError(typed === null ? BILLS.nameError : null);
    setAmountError(badAmount);
    if (typed === null) return focusField(0);
    if (badAmount) return focusField(1);
    setSaving(true);
    onStart();
    const r = await writer.add(writer.newCard({ month, kind, name: typed, amountCents: cents }));
    setSaving(false);
    // Closed meanwhile: the card is just there.
    if (r.ok) return open.current ? onAdded(r.value) : undefined;
    const problem = open.current ? nameProblem(r.error) : null;
    if (problem) {
      setNameError(problem);
      focusField(0);
    } else toast.show({ message: r.error.message });
  };
  return (
    <Sheet
      open
      onOpenChange={(o) => (o ? undefined : onClose())}
      onCloseAutoFocus={onCloseAutoFocus}
      title={withholding ? BILLS.addWithholding : BILLS.addBill}
      footer={
        <Button type="submit" form={form} variant="primary" size="large" fullWidth loading={saving} loadingText={BILLS.adding}>
          {withholding ? BILLS.add : BILLS.addBillSave}
        </Button>
      }
    >
      <form
        id={form}
        ref={fields}
        className={styles.amountForm}
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <TextField
          label={withholding ? BILLS.name : BILLS.billName}
          placeholder={withholding ? BILLS.withholdingPlaceholder : BILLS.billNamePlaceholder}
          value={name}
          onValueChange={(t) => {
            setName(t);
            setNameError(null);
          }}
          onKeyDown={(e) => {
            // The amount is next, until there is one.
            if (e.key !== "Enter" || !withholding || amount !== "") return;
            e.preventDefault();
            focusField(1);
          }}
          error={nameError ?? undefined}
          readOnly={saving}
          autoComplete="off"
          autoFocus
          enterKeyHint={withholding ? "next" : "done"}
        />
        {withholding ? (
          <MoneyField
            label={billAmountFieldLabel(month)}
            description={BILLS.amountHelp}
            value={amount}
            onValueChange={(t) => {
              setAmount(t);
              setAmountError(false);
            }}
            error={amountError ? BILLS.amountError : undefined}
            readOnly={saving}
            enterKeyHint="done"
          />
        ) : null}
      </form>
    </Sheet>
  );
}

// ---------- Hints

/** What an ⓘ opens. The one for bill cards leads on to the walkthrough, and brings hidden suggestions back. */
export function HintSheet({ about, onGuide, onShowSuggestions, onClose, onCloseAutoFocus }: { about: BillsHint; onGuide: () => void; onShowSuggestions: (() => void) | null } & SheetEnds) {
  const { title, paragraphs } = BILLS_HINTS[about];
  const cards = about === "cards";
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} onCloseAutoFocus={onCloseAutoFocus} title={title} scrollFocusable={!cards}>
      {paragraphs.map((p) => (
        <p key={p} className={styles.words}>
          {p}
        </p>
      ))}
      {cards ? (
        <ListCard className={styles.hintRows}>
          <NavigationRow title={BILLS_GUIDE_TITLE} icon="Note" onClick={onGuide} />
          {onShowSuggestions ? <NavigationRow title={BILLS.showSuggestions} icon="Eye" showChevron={false} onClick={onShowSuggestions} /> : null}
        </ListCard>
      ) : null}
    </Sheet>
  );
}
