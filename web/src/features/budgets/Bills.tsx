"use client";

import { useCallback, useEffect, useId, useLayoutEffect, useReducer, useRef, useState, type MouseEvent, type ReactNode } from "react";
import type { AppError } from "@/api/errors";
import type { ApiResult } from "@/api/client";
import { useMe } from "@/data/account";
import { useBills, useBillsWriter, type AddedBillCard, type BillCard, type BillMonth, type BillSuggestion } from "@/data/bills";
import { localToday } from "@/data/today";
import { useWelcome } from "@/shell/WelcomeHost";
import {
  BILLS_EDIT_TEXT,
  BILLS_GUIDE_KEY,
  billBalanceCents,
  billBalanceDraft,
  billLabelSaved,
  billRemovedText,
  billSuggestionsHiddenText,
  billTotals,
  billsEditing,
  billsEditingOn,
  billsEmptyPastMonth,
  billsSections,
  billsWalkthroughDue,
  isEditingBills,
  monthTitle,
  type BillKind,
  type BillsEditButton,
  type BillsHint,
} from "@/display";
import { Button, EmptyState, ErrorState, IconButton, InlineErrorBanner, MoneyField, SkeletonList, useToast } from "@/ui";
import { BillCardButton, MonthMath, SuggestedBillCard, at, type Place } from "./BillCards";
import { AddSheet, BillSheet, HintSheet, SetupSheet, type LabelPick, type LabelSave } from "./BillSheets";
import { BillsGuide } from "./BillsGuide";
import { BILLS } from "./strings";
import styles from "./Bills.module.css";

interface CardSheet {
  kind: "card";
  id: number;
  /** A card just added keeps its pending id here; `findCard` finds it by either. */
  typeId: string;
  /** The card as it was when the sheet opened, until the month has it. */
  card: BillCard;
  /** Right after Add: the add's `result`, and the sheet asks for a label. */
  setup: string | null;
  /** An add opened it: closing it shows its card on the page. */
  byAdd: boolean;
  /** Setup's label is being saved. */
  saving: LabelSave | null;
}

/** The one open sheet. What opens over a card's sheet is that sheet's own (BillSheets.tsx). [id]: tells one opening from the next. */
type OpenSheet = CardSheet | { kind: "add"; id: number; add: BillKind } | { kind: "hint"; id: number; about: BillsHint } | { kind: "guide"; id: number };

/** Focus to move once the month on screen is [ready] and no sheet is open: to the first of [to] that's there. */
interface FocusRequest {
  ready: (month: BillMonth) => boolean;
  to: readonly Place[];
  /** Only if nothing has focus. */
  lost?: boolean;
}

/** Sent to a card, a button or a heading that's marked with `data-place`; the empty state's own button is inside its mark. */
function placeIn(root: HTMLElement | null, place: Place): HTMLElement | null {
  const el = Array.from(root?.querySelectorAll<HTMLElement>("[data-place]") ?? []).find((e) => e.dataset.place === place);
  return el ? (el.matches("button, [tabindex]") ? el : el.querySelector("button")) : null;
}

/**
 * Budgets › Bills (`?view=bills`; Android `BillsContent`): the month's bill cards in their fixed places, then
 * withholding, each section with the server's total, and the month's math (Balance before − Bills − Withholding = Left)
 * when the month has a balance. A section shows only its cards; its Edit button opens its tools between the header and
 * the cards: suggestions and Add a bill, or Add withholding (design/bills-setup/edit-mode.md). Without cards they show by
 * themselves. `billsSections` says what shows, and `billsEditingOn` holds the mode, here only: leaving Bills ends it. A
 * past month is locked until its lock is tapped open (for this visit), as on Android.
 */
export function Bills({ month }: { month: string }) {
  const bills = useBills(month);
  const me = useMe().data;
  const welcome = useWelcome();
  const writer = useBillsWriter();
  const toast = useToast();
  const [editing, send] = useReducer(billsEditingOn, month, billsEditing);
  const [open, setOpen] = useState<OpenSheet | null>(null);
  // Past months unlocked by hand; they lock again next time Bills opens.
  const [unlocked, setUnlocked] = useState<ReadonlySet<string>>(new Set());
  // Pending ids of the suggestions added on this visit: a card keeps its place on the page when it's saved.
  const [added, setAdded] = useState<readonly string[]>([]);
  const [announced, setAnnounced] = useState({ n: 0, text: "" });
  /** `card`: one just added, to scroll to as well, once. */
  const [focus, setFocus] = useState<FocusRequest | { card: string } | null>(null);
  const root = useRef<HTMLDivElement>(null);
  /** What had focus when the open sheet (or the one before it, if that led here) opened. */
  const opener = useRef<HTMLElement | null>(null);
  /** Where focus goes when the closing sheet is gone, instead of back to its opener. */
  const afterwards = useRef<FocusRequest | { card: string } | null>(null);
  const nextId = useRef(1);
  const addsUnderWay = useRef(new Map<string, Promise<ApiResult<AddedBillCard>>>());

  // Another month: nothing is being edited, and no sheet, focus or scroll carries over.
  if (editing.month !== month) {
    send({ type: "monthChanged", month });
    setOpen(null);
    setFocus(null);
    setAnnounced({ n: 0, text: "" });
  }

  const { data } = bills;
  // Getting started comes first (ShellSheetOrder): Bills' guide waits until it has closed.
  const due = billsWalkthroughDue(bills.isPlaceholderData ? undefined : data, me, open !== null || welcome.busy);
  const sheetShown = open !== null || due;
  /** As it is now, for what runs after an answer or after a sheet is gone. */
  const now = useRef({ data, month, open, sheetShown });
  useLayoutEffect(() => {
    now.current = { data, month, open, sheetShown };
  });
  useEffect(() => {
    afterwards.current = null;
  }, [month]);

  /** The card's place on the page: the same before and after its add is saved. */
  const keyOf = useCallback((m: BillMonth, card: BillCard) => added.find((id) => writer.findCard(m, id)?.typeId === card.typeId) ?? card.typeId, [added, writer]);

  useEffect(() => {
    if (!focus || !data || sheetShown) return;
    if ("card" in focus) {
      const card = writer.findCard(data, focus.card);
      const el = card && placeIn(root.current, `card:${keyOf(data, card)}`);
      if (!el) return;
      setFocus(null);
      // Just far enough to show the whole card, clear of the tab bar and any toast (`scroll-padding`, global.css).
      const reduced = typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
      el.focus({ preventScroll: true });
      el.scrollIntoView?.({ block: "nearest", behavior: reduced ? "auto" : "smooth" });
      return;
    }
    if (!focus.ready(data)) return;
    setFocus(null);
    const active = document.activeElement;
    if (focus.lost && active && active !== document.body) return;
    for (const place of focus.to) {
      const el = placeIn(root.current, place);
      if (el) return el.focus();
    }
  }, [focus, data, sheetShown, writer, keyOf]);

  if (!data) {
    return bills.error ? (
      <ErrorState message={bills.error.readMessage} onRetry={() => void bills.refetch()} retrying={bills.isFetching} />
    ) : (
      <SkeletonList rows={6} label={BILLS.loading} />
    );
  }

  const past = data.month < localToday().slice(0, 7);
  const locked = past && !unlocked.has(data.month);
  const sections = billsSections(data, locked, editing);
  const totals = billTotals(data);
  const cardsOf = (kind: BillKind) => data.cards.filter((c) => c.kind === kind);

  const say = (error: AppError) => toast.show({ message: error.message });
  const announce = (text: string) => setAnnounced((a) => ({ n: a.n + 1, text }));

  // ---------- Sheets

  type NewSheet = OpenSheet extends infer S ? (S extends OpenSheet ? Omit<S, "id"> : never) : never;
  const show = (sheet: NewSheet) => {
    if (!now.current.sheetShown) opener.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    setFocus(null);
    const id = nextId.current++;
    setOpen({ ...sheet, id } as OpenSheet);
    return id;
  };
  const openCard = (card: BillCard, from: { setup: string | null; byAdd: boolean } = { setup: null, byAdd: false }) => show({ kind: "card", typeId: card.typeId, card, saving: null, ...from });
  const changeCard = (id: number, change: (s: CardSheet) => CardSheet) => setOpen((s) => (s?.kind === "card" && s.id === id ? change(s) : s));

  /** Closes the sheet [id], if it's still the open one. If an add opened it and its card is on the page, the page goes there. */
  const close = (id: number, showCard?: string) => {
    const { open: s, data: m } = now.current;
    if (s?.id !== id) return;
    const card = showCard ?? (s.kind === "card" && s.byAdd && m && writer.findCard(m, s.typeId) ? s.typeId : null);
    if (card !== null) afterwards.current = { card };
    setOpen(null);
  };
  const closeAutoFocus = (event: Event) => {
    // Another sheet took this one's place, and has focus.
    if (now.current.sheetShown) return event.preventDefault();
    const next = afterwards.current;
    const from = opener.current;
    afterwards.current = null;
    opener.current = null;
    if (!next && !from?.isConnected) return;
    event.preventDefault();
    // Back to the opener, unless that went with what the sheet did. Suggestions that are coming back take focus from there.
    if (!next || ("ready" in next && !next.lost)) from?.focus();
    if (next) setFocus(next);
  };

  // ---------- Adding

  /** The card shows and its sheet opens at once; a label picked before the server answers waits for it. */
  const addSuggestion = (s: BillSuggestion) => {
    // A second tap.
    if (now.current.open) return;
    const card = writer.newCard({ month: data.month, kind: "bill", name: s.name, suggestionKey: s.key });
    const { pendingId } = card;
    // Before the card is listed, so the tools don't go away meanwhile.
    send({ type: "addStarted", kind: "bill", month: data.month });
    setAdded((a) => [...a.filter((id) => id !== pendingId), pendingId]);
    const id = openCard(
      { typeId: pendingId, name: s.name, kind: "bill", amountCents: null, payee: null, paid: false, source: null, labelId: null, labelName: null, endMonth: null, labelFrom: null },
      { setup: "new", byAdd: true },
    );
    const adding = writer.add(card);
    addsUnderWay.current.set(pendingId, adding);
    void adding.then((r) => {
      if (r.ok) {
        const saved = r.value.month.cards.find((c) => c.typeId === r.value.typeId);
        // An old import that still has its label has nothing to set up.
        return changeCard(id, (o) => (o.setup === null ? o : { ...o, card: saved ?? o.card, setup: saved?.labelId != null && o.saving === null ? null : r.value.result }));
      }
      const { month: shown, open: sheet } = now.current;
      if (shown === card.month) {
        // The card goes. If focus was on it, or in its sheet, it goes to the suggestion that's back.
        const back: FocusRequest = { ready: (m) => !writer.findCard(m, pendingId), to: [`add:${s.key}`, "add-bill"], lost: true };
        if (sheet?.kind === "card" && sheet.typeId === pendingId) {
          afterwards.current = back;
          setOpen(null);
        } else if (!sheet) setFocus(back);
      }
      say(r.error);
    });
  };

  /** A typed card was saved with its form open. */
  const typedAdded = (id: number, kind: BillKind, { typeId, result, month: saved }: AddedBillCard) => {
    if (now.current.open?.id !== id) return;
    const card = saved.cards.find((c) => c.typeId === typeId);
    // Withholding has nothing to set up, nor has an old import that still has its label.
    if (kind === "withholding" || !card) close(id, typeId);
    else openCard(card, { setup: card.labelId === null ? result : null, byAdd: true });
  };

  const saveSetupLabel = async (sheet: CardSheet, label: LabelPick) => {
    if (sheet.saving) return;
    const create = label.id === null;
    changeCard(sheet.id, (s) => ({ ...s, saving: create ? "creating" : "saving" }));
    const r = await (label.id === null ? writer.createLabel(sheet.typeId, label.name, data.month) : writer.setLabel(sheet.typeId, label, data.month));
    if (!r.ok) {
      changeCard(sheet.id, (s) => ({ ...s, saving: null }));
      // A failed add says so itself.
      const add = await addsUnderWay.current.get(sheet.typeId);
      if (!add || add.ok) say(r.error);
      return;
    }
    close(sheet.id);
    const text = billLabelSaved(r.value, { justAdded: true, created: create });
    if (text) toast.show({ message: text });
  };

  const remove = async (sheet: CardSheet, card: BillCard) => {
    const same = cardsOf(card.kind);
    const i = same.findIndex((c) => c.typeId === card.typeId);
    const next = same[i + 1] ?? same[i - 1];
    const add: Place = card.kind === "bill" ? "add-bill" : "add-withholding";
    afterwards.current = { ready: (m) => !writer.findCard(m, card.typeId), to: next ? [`card:${keyOf(data, next)}`, add] : [add], lost: true };
    setOpen((s) => (s?.id === sheet.id ? null : s));
    const r = await writer.remove(card.typeId, data.month);
    if (!r.ok) {
      const adding = await addsUnderWay.current.get(sheet.typeId);
      if (!adding || adding.ok) say(r.error);
      return;
    }
    const removal = r.value;
    const undo = async () => {
      const back = await writer.undoRemove(removal);
      if (!back.ok) say(back.error);
    };
    toast.show({ message: billRemovedText(removal), ...(removal.canUndo ? { actionLabel: BILLS.undo, onAction: () => void undo() } : {}) });
  };

  // ---------- Suggestions

  /** Hides one, or all of them (null), with Undo. Focus goes to the next one, else to Add a bill. */
  const hide = async (s: BillSuggestion | null) => {
    const { suggestions } = data;
    const next = s ? suggestions[suggestions.findIndex((x) => x.key === s.key) + 1] : undefined;
    const request: FocusRequest = { ready: (m) => !m.suggestions.some((x) => s === null || x.key === s.key), to: next ? [`hide:${next.key}`, "add-bill"] : ["add-bill"] };
    setFocus(request);
    const r = await writer.hideSuggestions(data.month, s?.key ?? null);
    if (!r.ok) {
      setFocus((f) => (f === request ? null : f));
      return say(r.error);
    }
    const hidden = r.value;
    const undo = async () => {
      send({ type: "hideUndone", month: hidden.month });
      const back = await writer.restoreSuggestions(hidden);
      if (!back.ok) say(back.error);
    };
    toast.show({ message: billSuggestionsHiddenText(hidden), actionLabel: BILLS.undo, onAction: () => void undo() });
  };

  /** They show when the month refetches, as only the server knows what was hidden; then focus goes to their heading. */
  const showSuggestions = async (hintId?: number) => {
    send({ type: "suggestionsShown", month: data.month });
    const request: FocusRequest = { ready: (m) => m.suggestions.length > 0, to: ["suggested"] };
    if (hintId === undefined) setFocus(request);
    else {
      close(hintId);
      afterwards.current = request;
    }
    const r = await writer.restoreSuggestions(null);
    if (r.ok) return;
    setFocus((f) => (f === request ? null : f));
    say(r.error);
  };

  // ---------- The rest

  const toggleEditing = (kind: BillKind) => {
    send({ type: "toggled", kind });
    announce(BILLS_EDIT_TEXT.announced(kind, !isEditingBills(editing, kind)));
  };
  const toggleLock = () => {
    if (!locked) send({ type: "locked" });
    setUnlocked((u) => {
      const next = new Set(u);
      if (!next.delete(data.month)) next.add(data.month);
      return next;
    });
  };
  const closeGuide = () => {
    setOpen(null);
    // From the hint it was seen before, so there's nothing to save.
    if (me?.seenGuides?.includes(BILLS_GUIDE_KEY) === false) void writer.markWalkthroughSeen();
  };

  const { bills: billTools, withholding: withholdingTools } = sections;
  const cards = (kind: BillKind) => (
    <ul className={styles.grid}>
      {cardsOf(kind).map((c) => {
        const key = keyOf(data, c);
        return (
          <li key={key}>
            <BillCardButton card={c} place={`card:${key}`} onOpen={() => openCard(c)} />
          </li>
        );
      })}
    </ul>
  );
  const tapACard = <p className={styles.small}>{BILLS_EDIT_TEXT.tapACard}</p>;
  const hasBills = data.cards.some((c) => c.kind === "bill");
  const hasWithholding = data.cards.some((c) => c.kind === "withholding");

  return (
    // While another month loads this one stays on screen, and can't be changed under the other's name.
    <div ref={root} className={styles.bills} aria-busy={bills.isPlaceholderData || undefined} inert={bills.isPlaceholderData}>
      {bills.error ? <InlineErrorBanner message={bills.error.readMessage} onRetry={() => void bills.refetch()} /> : null}
      <Section
        kind="bill"
        title={BILLS.section}
        total={hasBills ? totals.billsTotalText : null}
        button={billTools.button}
        onToggle={() => toggleEditing("bill")}
        about={BILLS.aboutCards}
        onAbout={() => show({ kind: "hint", about: "cards" })}
      >
        {billTools.suggestions ? <Suggestions suggestions={data.suggestions} onAdd={addSuggestion} onHide={(s) => void hide(s)} onSkip={() => placeIn(root.current, "add-bill")?.focus()} /> : null}
        {billTools.addBill ? <AddButton place="add-bill" text={BILLS.addBill} onClick={() => show({ kind: "add", add: "bill" })} /> : null}
        {billTools.showSuggestions ? (
          <Button variant="text" className={styles.showSuggestions} onClick={() => void showSuggestions()}>
            {BILLS.showSuggestions}
          </Button>
        ) : null}
        {billTools.tapACard ? tapACard : null}
        {hasBills ? cards("bill") : null}
        {billTools.empty ? (
          <div data-place={at("add-bill")}>
            <EmptyState
              icon="Calendar"
              headingLevel="h3"
              title={past ? billsEmptyPastMonth(data.month) : BILLS.emptyTitle}
              body={past ? BILLS.emptyPastBody : BILLS.emptyBody}
              actionLabel={billTools.empty.addBill ? BILLS.addBill : undefined}
              onAction={() => show({ kind: "add", add: "bill" })}
              secondActionLabel={billTools.empty.showSuggestions ? BILLS.showSuggestions : undefined}
              onSecondAction={() => void showSuggestions()}
            />
          </div>
        ) : null}
      </Section>
      {/* A past month's lock sits above Withholding (it also locks that and "Balance before"), as on Android. */}
      {past ? (
        <Button variant="secondary" fullWidth icon={locked ? "Lock" : "Unlock"} onClick={toggleLock}>
          {locked ? BILLS.unlock(monthTitle(data.month)) : BILLS.lock(monthTitle(data.month))}
        </Button>
      ) : null}
      {withholdingTools.shown ? (
        <Section
          kind="withholding"
          title={BILLS.withholding}
          total={hasWithholding ? totals.withholdingTotalText : null}
          button={withholdingTools.button}
          onToggle={() => toggleEditing("withholding")}
          about={BILLS.aboutWithholding}
          onAbout={() => show({ kind: "hint", about: "withholding" })}
        >
          {withholdingTools.whatItIs ? <p className={styles.small}>{BILLS.withholdingEmpty}</p> : null}
          {withholdingTools.add ? <AddButton place="add-withholding" text={BILLS.addWithholding} onClick={() => show({ kind: "add", add: "withholding" })} /> : null}
          {withholdingTools.tapACard ? tapACard : null}
          {hasWithholding ? cards("withholding") : null}
        </Section>
      ) : null}
      {locked ? null : <BalanceBefore key={data.month} month={data} onAbout={() => show({ kind: "hint", about: "balance" })} />}
      {totals.balanceBeforeText !== null && totals.leftText !== null ? (
        <MonthMath
          label={BILLS.monthMath}
          balanceBefore={totals.balanceBeforeText}
          bills={totals.billsTotalText}
          withholding={totals.withholdingTotalText}
          left={totals.leftText}
          leftNegative={totals.leftNegative}
        />
      ) : null}
      <span className="visually-hidden" role="status">
        {announced.text ? <span key={announced.n}>{announced.text}</span> : null}
      </span>
      {sheet()}
    </div>
  );

  function sheet(): ReactNode {
    if (!open) return due ? <BillsGuide onClose={closeGuide} onCloseAutoFocus={closeAutoFocus} /> : null;
    const { id } = open;
    const ends = { onClose: () => close(id), onCloseAutoFocus: closeAutoFocus };
    switch (open.kind) {
      case "guide":
        return <BillsGuide onClose={closeGuide} onCloseAutoFocus={closeAutoFocus} />;
      case "hint":
        return (
          <HintSheet
            about={open.about}
            onGuide={() => show({ kind: "guide" })}
            onShowSuggestions={sections.hintShowSuggestions ? () => void showSuggestions(id) : null}
            {...ends}
          />
        );
      case "add":
        return <AddSheet key={id} kind={open.add} month={data!.month} onStart={() => send({ type: "addStarted", kind: open.add, month: data!.month })} onAdded={(a) => typedAdded(id, open.add, a)} {...ends} />;
      case "card": {
        const card = writer.findCard(data!, open.typeId) ?? open.card;
        return open.setup !== null ? (
          <SetupSheet key={id} card={card} month={data!} result={open.setup} saving={open.saving} onPick={(l) => void saveSetupLabel(open, l)} {...ends} />
        ) : (
          <BillSheet key={id} card={card} month={data!} locked={locked} onRemove={() => void remove(open, card)} {...ends} />
        );
      }
    }
  }
}

/**
 * A section: its title and total (one heading), ⓘ, and its Edit or Done [button] at the end. The total and the button go
 * on a second line when they don't fit on the first.
 */
function Section({ kind, title, total, button, onToggle, about, onAbout, children }: { kind: BillKind; title: string; total: string | null; button: BillsEditButton | null; onToggle: () => void; about: string; onAbout: () => void; children: ReactNode }) {
  const id = useId();
  return (
    <section className={styles.section} aria-labelledby={id}>
      <div className={styles.sectionHead}>
        <div className={styles.sectionStart}>
          <h2 id={id} className={styles.sectionTitle}>
            {title}
            {total !== null ? <span className="visually-hidden">{` ${total}`}</span> : null}
          </h2>
          <IconButton icon="Info" tone="muted" label={about} aria-haspopup="dialog" onClick={onAbout} />
        </div>
        <div className={styles.sectionEnd}>
          {total !== null ? (
            <span className={`${styles.sectionTotal} num`} aria-hidden="true">
              {total}
            </span>
          ) : null}
          {button ? (
            <Button variant="text" className={styles.editButton} aria-label={BILLS_EDIT_TEXT.spoken(kind, button)} onClick={onToggle}>
              {/* Both words, so it's as wide as the wider one and the total doesn't move. */}
              <span className={styles.editWords}>
                {(["edit", "done"] as const).map((b) => (
                  <span key={b} className={b === button ? undefined : styles.otherWord}>
                    {BILLS_EDIT_TEXT.button(b)}
                  </span>
                ))}
              </span>
            </Button>
          ) : null}
        </div>
      </div>
      {children}
    </section>
  );
}

const AddButton = ({ place, text, onClick }: { place: Place; text: string; onClick: () => void }) => (
  <Button icon="Plus" data-place={place} className={styles.addButton} onClick={onClick}>
    {text}
  </Button>
);

function Suggestions({ suggestions, onAdd, onHide, onSkip }: { suggestions: readonly BillSuggestion[]; onAdd: (s: BillSuggestion) => void; onHide: (s: BillSuggestion | null) => void; onSkip: () => void }) {
  return (
    <div className={styles.suggestions}>
      <div className={styles.suggestedHead}>
        <h3 className={styles.smallHeading} tabIndex={-1} data-place={at("suggested")}>
          {BILLS.suggested}
        </h3>
        <Button variant="text" className={styles.hideAll} aria-label={BILLS.hideAllA11y} onClick={() => onHide(null)}>
          {BILLS.hideAll}
        </Button>
      </div>
      <a
        href="#add-bill"
        className={styles.skip}
        onClick={(e: MouseEvent) => {
          e.preventDefault();
          onSkip();
        }}
      >
        {BILLS.skipSuggestions}
      </a>
      <ul className={styles.grid} aria-label={BILLS.suggestedList}>
        {suggestions.map((s) => (
          <li key={s.key}>
            <SuggestedBillCard suggestion={s} onAdd={() => onAdd(s)} onHide={() => onHide(s)} />
          </li>
        ))}
      </ul>
    </div>
  );
}

/**
 * "Balance before" (Android `BalanceBeforeField`): what's typed saves on Enter or on leaving the field; blank clears it,
 * unchanged text saves nothing. The math below shows it at once and goes back if the server says no. What's typed while a
 * save is under way stays.
 */
function BalanceBefore({ month, onAbout }: { month: BillMonth; onAbout: () => void }) {
  const writer = useBillsWriter();
  const toast = useToast();
  // null: not edited, so the field shows the month's balance.
  const [draft, setDraft] = useState<string | null>(null);
  const [error, setError] = useState(false);
  /** The text being saved: leaving the field after Enter doesn't save it again. */
  const sending = useRef<string | null>(null);
  const save = async () => {
    if (draft === null || draft === sending.current) return;
    const cents = billBalanceCents(draft);
    if (cents === "invalid") return setError(true);
    if (cents === month.balanceBeforeCents) return setDraft(null);
    sending.current = draft;
    const r = await writer.setBalance(month.month, cents);
    if (sending.current === draft) sending.current = null;
    if (r.ok) setDraft((d) => (d === draft ? null : d));
    else toast.show({ message: r.error.message });
  };
  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        void save();
      }}
    >
      <MoneyField
        label={BILLS.balanceBefore}
        labelAction={<IconButton icon="Info" tone="muted" label={BILLS.aboutBalance} aria-haspopup="dialog" onClick={onAbout} />}
        placeholder={BILLS.balancePlaceholder}
        description={BILLS.balanceHelp}
        value={draft ?? billBalanceDraft(month)}
        onValueChange={(t) => {
          setDraft(t);
          setError(false);
        }}
        onBlur={() => void save()}
        error={error ? BILLS.amountError : undefined}
        enterKeyHint="done"
      />
    </form>
  );
}
