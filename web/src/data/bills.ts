"use client";

import { keepPreviousData, replaceEqualDeep, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { useSyncExternalStore } from "react";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import { fromCode, OFFLINE } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { BILL_PENDING_PREFIX, BILLS_GUIDE_KEY, billIsPending, billMonthWithAmount, billMonthWithBalance, billMonthWithCards, billNameKey, type BillKind } from "@/display";
import { accountKeys, type Me } from "./account";
import { addSeenGuide, forgetSeenGuides, withSeenGuides } from "./seenGuides";
import { localToday } from "./today";

export type BillMonth = components["schemas"]["BillMonthDto"];
export type BillCard = BillMonth["cards"][number];
export type BillHistory = components["schemas"]["BillHistoryDto"];
export type BillSuggestion = components["schemas"]["BillSuggestionDto"];
/** What an add answers: the card's real `typeId`, `result` (`billAddedText`) and the month with the card in it. */
export type AddedBillCard = components["schemas"]["CreatedBillTypeDto"];

/** Query keys (PLAN §7): `['bills', month]`, `['bills', 'history', typeId, month]`. */
export const billKeys = {
  all: ["bills"] as const,
  month: (month: string) => ["bills", month] as const,
  histories: ["bills", "history"] as const,
  history: (typeId: string, month: string) => ["bills", "history", typeId, month] as const,
};

/** In the cache while the writer holds anything of this session's; clearing the caches takes it away, which ends the session here. */
const SESSION_KEY = ["bills-session"] as const;

const isMonth = (d: unknown): d is BillMonth => !!d && typeof d === "object" && "cards" in d;
const SIGNED_OUT = { ok: false, error: fromCode(401, "unauthorized", null) } as const;

/**
 * `GET /v1/bills/{month}` (shared `BillsRepository.month`): the month's cards in their fixed order with the server's
 * totals and Left, and the changes under way drawn over them. Switching months keeps the last one on screen until the
 * new one arrives.
 */
export function useBills(month: string) {
  const writer = useBillsWriter();
  return useQuery({
    queryKey: billKeys.month(month),
    queryFn: ({ signal }) => writer.fetchMonth(month, signal),
    placeholderData: keepPreviousData,
  });
}

/**
 * `GET /v1/bill-types/{id}/chart?month=` (shared `history`): 12 months up to [month] and the server's average / high /
 * low. A pending card has no chart to ask for; once it's saved, its pending id asks for the real card's.
 */
export function useBillHistory(typeId: string | null, month: string) {
  const writer = useBillsWriter();
  const id = useBillCardId(typeId ?? "");
  return useQuery({
    queryKey: billKeys.history(id, month),
    enabled: typeId !== null && !billIsPending(id),
    queryFn: ({ signal }) => writer.fetchHistory(id, month, signal),
  });
}

/** [typeId], or for a pending card the saved card's id as soon as it's known (never later than the add's month shows it). */
export function useBillCardId(typeId: string): string {
  const writer = useBillsWriter();
  const id = () => writer.savedCardId(typeId) ?? typeId;
  return useSyncExternalStore(writer.subscribe, id, id);
}

/**
 * Ties a bill card to a label, or clears it (`BillsWriter.setLabel`). [month]: the one on screen, from which a label
 * taken from an old card counts; left out, the server's current month.
 */
export function useSetBillLabel() {
  const writer = useBillsWriter();
  return (typeId: string, label: { id: string; name: string } | null, month?: string) => writer.setLabel(typeId, label, month);
}

/** Sets one card's amount for a month, or with null removes the bill amount typed in for it (`BillsWriter.setAmount`). */
export function useSetBillAmount() {
  const writer = useBillsWriter();
  return (typeId: string, month: string, cents: number | null) => writer.setAmount(typeId, month, cents);
}

/** Sets the month's "Balance before", or with null clears it (`BillsWriter.setBalance`). */
export function useSetBillBalance() {
  const writer = useBillsWriter();
  return (month: string, cents: number | null) => writer.setBalance(month, cents);
}

const writers = new WeakMap<QueryClient, BillsWriter>();

/** The Bills writer for this query cache: one per cache, so an add or an Undo outlives the page that started it. */
export function useBillsWriter(): BillsWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w) {
    w = new BillsWriter(api, qc);
    writers.set(qc, w);
  } else w.api = api;
  return w;
}

/** A card to add, from `BillsWriter.newCard`. Adding the same one again is safe: the server knows it by its [createId]. */
export interface NewBillCard {
  /** The month on screen: the card shows from it on. */
  readonly month: string;
  readonly kind: BillKind;
  readonly name: string;
  /** Withholding's amount for [month] (required there, $0 allowed); null for a bill. */
  readonly amountCents: number | null;
  /** The suggestion it's from, which shows it at once as [pendingId]; null for a typed one, which shows once saved. */
  readonly suggestionKey: string | null;
  readonly createId: string;
  /** Its `typeId` until the server answers. */
  readonly pendingId: string;
}

/** A card removed from [month] on; hand it to `BillsWriter.undoRemove`. */
export interface BillRemoval {
  readonly typeId: string;
  readonly cardName: string;
  readonly month: string;
  /** False: it was already removed. */
  readonly canUndo: boolean;
  /** What the server needs to put it back. */
  readonly previous: components["schemas"]["BillTypePreviousDto"] | null;
  /** Where the card sat in each loaded month, so Undo shows it at once. */
  readonly places: ReadonlyMap<string, { index: number; card: BillCard }>;
}

/** The suggestions a hide took off the screen; hand it to `BillsWriter.restoreSuggestions` for Undo. */
export interface HiddenBillSuggestions {
  /** The month on screen when they were hidden (for the `hideUndone` event). */
  readonly month: string;
  readonly suggestions: readonly BillSuggestion[];
  /** "Hide all", rather than one card's ×. */
  readonly all: boolean;
  /** Each loaded month's suggestions before the hide. */
  readonly before: ReadonlyMap<string, readonly BillSuggestion[]>;
}

/** A change drawn on a month: the same object back when it doesn't touch it. */
type Draw = (m: BillMonth) => BillMonth;

/** An add this session, by its pending id. [savedId]: there before a month shows the add's answer; [done] comes after. */
interface Add {
  readonly name: string;
  readonly kind: BillKind;
  savedId: string | null;
  settled: boolean;
  readonly done: Promise<ApiResult<string>>;
  readonly finish: (r: ApiResult<string>) => void;
}

interface Write<T> {
  /** Shown while the call runs; dropped after it, whatever the outcome. */
  draw?: Draw;
  /** The card it changes: a pending one waits for its add, and goes out with the real id. */
  typeId?: string;
  /** An add's pending id: drawn before the changes that are waiting for it. */
  adds?: string;
  send: (typeId: string) => Promise<ApiResult<T>>;
  /** What the answer does to the months here: the server's copy of one, and the change drawn on the others until they refetch. */
  saved: (value: T) => { reply?: BillMonth; draw?: Draw };
  /** What refetches after it (default: the months and the charts). */
  refetch?: Refetch;
}

type Refetch = "all" | "charts" | "none";

/**
 * Mirrors the shared `BillsRepositoryImpl` for the web cache. A month in the cache is the server's last answer ([base])
 * with the changes under way ([draws]) drawn over it, so a refetch that lands during a change can't undo it, and a
 * rollback just drops the change. After every write, saved or not, the charts and months refetch: a label or an amount
 * on one card can change another's chart. Results are `ApiResult`s; the screen shows `error.message`.
 */
export class BillsWriter {
  /** Replaced when the caches are cleared (sign-out, another family): nothing from before may be sent or written after. */
  private session = {};
  private readonly base = new Map<string, BillMonth>();
  private draws: { draw: Draw; typeId: string | undefined }[] = [];
  /** Bumped by each saved or failed write: a fetch that started before it is asked again rather than shown. */
  private marks = 0;
  /** Orders the writes as they were sent; [replied]: the newest one whose copy of a month is in [base]. */
  private sent = 0;
  private readonly replied = new Map<string, number>();
  /** Months whose refetch a write canceled, to start again. */
  private readonly canceled = new Set<string>();
  private readonly adds = new Map<string, Add>();
  /** Adds without a clear answer → the `createId` they used, which the same card uses again. */
  private readonly unanswered = new Map<string, string>();
  private readonly sending = new Map<string, Promise<ApiResult<AddedBillCard>>>();
  /** The walkthrough's "seen" wasn't saved; the next month that loads sends it once more. */
  private guideUnsaved = false;
  /** The cards, removals and hides handed out → their session: one from before a sign-out is refused after it. */
  private readonly handedOut = new WeakMap<object, object>();
  private readonly listeners = new Set<() => void>();

  constructor(
    public api: Api,
    private readonly qc: QueryClient,
  ) {
    qc.setQueryDefaults(SESSION_KEY, { gcTime: Infinity });
    qc.getQueryCache().subscribe((e) => {
      if (e.type === "removed" && e.query.queryKey[0] === SESSION_KEY[0]) this.end();
    });
  }

  // ---------- The session

  private begin(): object {
    if (this.qc.getQueryData(SESSION_KEY) === undefined) this.qc.setQueryData(SESSION_KEY, true);
    return this.session;
  }

  private end() {
    this.session = {};
    this.draws = [];
    const waiting = [...this.adds.values()];
    for (const kept of [this.base, this.replied, this.canceled, this.adds, this.unanswered, this.sending]) kept.clear();
    this.guideUnsaved = false;
    forgetSeenGuides(this.qc);
    for (const add of waiting) add.finish(SIGNED_OUT);
    this.notify();
  }

  private handOut<T extends object>(o: T, session: object): T {
    this.handedOut.set(o, session);
    return o;
  }

  /** For `useBillCardId`. */
  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  private notify() {
    for (const l of [...this.listeners]) l();
  }

  // ---------- Loading

  /** A month's query function: the server's month with the changes under way, so a refetch puts a pending card back. */
  async fetchMonth(month: string, signal?: AbortSignal): Promise<BillMonth> {
    const session = this.begin();
    const { api } = this;
    const m = await this.latest(session, () => unwrap(api.GET("/v1/bills/{month}", { params: { path: { month }, query: { today: localToday() } }, signal })));
    if (session !== this.session) return m;
    this.base.set(month, m);
    this.saveGuideAgain();
    return this.shown(m);
  }

  /** A chart's query function. */
  fetchHistory(typeId: string, month: string, signal?: AbortSignal): Promise<BillHistory> {
    const session = this.begin();
    const { api } = this;
    return this.latest(session, () => unwrap(api.GET("/v1/bill-types/{id}/chart", { params: { path: { id: typeId }, query: { month } }, signal })));
  }

  /** What [get] answers, asked again while a write lands meanwhile. */
  private async latest<T>(session: object, get: () => Promise<T>): Promise<T> {
    for (;;) {
      const marks = this.marks;
      const value = await get();
      if (marks === this.marks || session !== this.session) return value;
    }
  }

  private shown(m: BillMonth): BillMonth {
    return this.draws.reduce((month, d) => d.draw(month), m);
  }

  /** The loaded months as they show, also with a change that's about to. */
  private loaded(): BillMonth[] {
    return this.qc.getQueriesData({ queryKey: billKeys.all }).flatMap(([, d]) => {
      if (!isMonth(d)) return [];
      const base = this.base.get(d.month);
      return [base ? this.shown(base) : d];
    });
  }

  /** Puts [month] in the cache. [answer]: the server just sent it; else it's as old, and as stale, as it was. */
  private put(month: BillMonth, answer: boolean) {
    const key = billKeys.month(month.month);
    const query = this.qc.getQueryCache().find({ queryKey: key, exact: true });
    if (answer || !query) {
      this.qc.setQueryData<BillMonth>(key, month);
      return;
    }
    const { data, dataUpdatedAt, isInvalidated } = query.state;
    if (replaceEqualDeep(data, month) === data) return;
    this.qc.setQueryData<BillMonth>(key, month, { updatedAt: dataUpdatedAt });
    if (isInvalidated) query.invalidate();
  }

  /** Draws every loaded month again. */
  private render() {
    for (const { month } of this.loaded()) {
      const base = this.base.get(month);
      if (base) this.put(this.shown(base), false);
    }
  }

  // ---------- Writing

  private async write<T>(w: Write<T>): Promise<ApiResult<T>> {
    const session = this.begin();
    const { draw } = w;
    let saved: { reply?: BillMonth; draw?: Draw } = {};
    let sent = 0;
    let refetch = w.refetch ?? "all";
    try {
      if (draw) {
        // First in the list, so a query that starts from here on has it; then on screen, once no older answer can land on it.
        for (const m of this.loaded()) if (!this.base.has(m.month)) this.base.set(m.month, m);
        const at = this.draws.findIndex((d) => w.adds !== undefined && d.typeId === w.adds);
        this.draws.splice(at < 0 ? this.draws.length : at, 0, { draw, typeId: w.typeId });
        await this.cancelMonths();
        if (session !== this.session) return SIGNED_OUT;
        this.render();
      }
      const id = await this.realId(w.typeId ?? "");
      if (session !== this.session) return SIGNED_OUT;
      if (!id.ok) {
        // Nothing was sent, and the add refetched already.
        refetch = "none";
        return id;
      }
      sent = ++this.sent;
      const r = await w.send(id.value);
      if (r.ok) saved = w.saved(r.value);
      return r;
    } finally {
      if (session === this.session) this.settle(sent, draw, saved, refetch);
    }
  }

  /**
   * Stops the months' refetches (a canceled one would put back what was there when it started). One that's loading for
   * the first time goes on: it has nothing to put back, and its query function draws the change.
   */
  private async cancelMonths() {
    const months = { queryKey: billKeys.all, predicate: (q: { state: { data: unknown } }) => isMonth(q.state.data) };
    for (const q of this.qc.getQueryCache().findAll({ ...months, fetchStatus: "fetching" })) this.canceled.add((q.state.data as BillMonth).month);
    await this.qc.cancelQueries(months);
  }

  private settle(sent: number, draw: Draw | undefined, saved: { reply?: BillMonth; draw?: Draw }, refetch: Refetch) {
    if (refetch !== "none") this.marks++;
    for (const m of this.loaded()) if (!this.base.has(m.month)) this.base.set(m.month, m);
    this.draws = this.draws.filter((d) => d.draw !== draw);
    // An answer overtaken by a later write's doesn't have that one's change: only its own is taken.
    const reply = saved.reply && sent > (this.replied.get(saved.reply.month) ?? 0) ? saved.reply : undefined;
    if (saved.draw) for (const [month, m] of this.base) this.base.set(month, saved.draw(m));
    if (reply) {
      this.base.set(reply.month, reply);
      this.replied.set(reply.month, sent);
      this.put(this.shown(reply), true);
    }
    this.render();
    if (refetch === "all") void this.qc.invalidateQueries({ queryKey: billKeys.all });
    else {
      if (refetch === "charts") void this.qc.invalidateQueries({ queryKey: billKeys.histories });
      for (const month of this.canceled) void this.qc.invalidateQueries({ queryKey: billKeys.month(month), exact: true });
    }
    this.canceled.clear();
  }

  /** [typeId], or for a pending card the saved card's id once its add has an answer (its error if that failed). */
  private realId(typeId: string): Promise<ApiResult<string>> | ApiResult<string> {
    if (!billIsPending(typeId)) return { ok: true, value: typeId };
    // Not there: from before the caches were cleared.
    return this.adds.get(typeId)?.done ?? SIGNED_OUT;
  }

  /** [c] is the card [typeId] names: by id, by the other of its pending and saved ids, or while its add is under way by its name. */
  private isCard(typeId: string, c: BillCard): boolean {
    if (c.typeId === typeId) return true;
    for (const [pendingId, add] of this.adds) {
      if (pendingId !== typeId && add.savedId !== typeId) continue;
      if (add.savedId !== null) return c.typeId === add.savedId || c.typeId === pendingId;
      // A refetch can bring the saved card before its id is known here.
      return !add.settled && c.kind === add.kind && c.endMonth === null && billNameKey(c.name) === billNameKey(add.name);
    }
    return false;
  }

  /** The card [typeId] names in [month], also while its id changes from pending to saved. */
  findCard(month: BillMonth, typeId: string): BillCard | undefined {
    return month.cards.find((c) => c.typeId === typeId) ?? month.cards.find((c) => this.isCard(typeId, c));
  }

  private onCard(typeId: string, change: (c: BillCard) => BillCard): Draw {
    return (m) => (this.findCard(m, typeId) ? { ...m, cards: m.cards.map((c) => (this.isCard(typeId, c) ? change(c) : c)) } : m);
  }

  // ---------- Adding

  /**
   * A card to [add] from [month] on. After an add that got no clear answer, the same card again has the same `createId`,
   * so it can't be added twice. Its pending id is known from here on: a write on it waits, even before [add] is called.
   */
  newCard(o: { month: string; kind: BillKind; name: string; amountCents?: number | null; suggestionKey?: string | null }): NewBillCard {
    this.begin();
    const card = { month: o.month, kind: o.kind, name: o.name, amountCents: o.amountCents ?? null, suggestionKey: o.suggestionKey ?? null };
    const createId = this.unanswered.get(addKey(card)) ?? crypto.randomUUID();
    const made = this.handOut({ ...card, createId, pendingId: BILL_PENDING_PREFIX + createId }, this.session);
    this.track(made);
    return made;
  }

  private track(card: NewBillCard): Add {
    const now = this.adds.get(card.pendingId);
    if (now && !now.settled) return now;
    let finish: Add["finish"] = () => undefined;
    const done = new Promise<ApiResult<string>>((resolve) => (finish = resolve));
    const add: Add = { name: card.name, kind: card.kind, savedId: null, settled: false, done, finish };
    this.adds.set(card.pendingId, add);
    return add;
  }

  /** The saved card's id for a `NewBillCard.pendingId`, known before the add puts that card in a month; null until then. */
  savedCardId(pendingId: string): string | null {
    return this.adds.get(pendingId)?.savedId ?? null;
  }

  /**
   * Adds [card] (`POST /v1/bills/{month}/types`). A suggestion's card shows at once in place of the suggestion, and goes
   * back if the server says no; a typed one shows once saved. No answer: sent once more. A name that's taken is an error
   * about the "name" field. The same card again while it's being sent is the same add.
   */
  async add(card: NewBillCard): Promise<ApiResult<AddedBillCard>> {
    if (this.handedOut.get(card) !== this.begin()) return SIGNED_OUT;
    const { sending } = this;
    const already = sending.get(card.createId);
    if (already) return already;
    const adding = this.send(card).finally(() => {
      if (sending.get(card.createId) === adding) sending.delete(card.createId);
    });
    sending.set(card.createId, adding);
    return adding;
  }

  private async send(card: NewBillCard): Promise<ApiResult<AddedBillCard>> {
    const { api, session } = this;
    const add = this.track(card);
    this.unanswered.set(addKey(card), card.createId);
    const { kind, name, amountCents, suggestionKey, createId, month } = card;
    const request = () => call(api.POST("/v1/bills/{month}/types", { params: { path: { month }, query: { today: localToday() } }, body: { createId, kind, name, suggestionKey, amountCents } }));
    const optimistic = suggestionKey !== null;
    let result: ApiResult<string> = { ok: false, error: OFFLINE };
    try {
      const r = await this.write<AddedBillCard>({
        draw: optimistic ? (m) => withAdded(m, card, card.pendingId) : undefined,
        adds: card.pendingId,
        send: async () => {
          let r = await request();
          if (!r.ok && r.error.kind === "offline" && session === this.session) r = await request();
          if (session !== this.session) return r;
          if (r.ok || (r.error.kind !== "offline" && r.error.kind !== "server")) this.unanswered.delete(addKey(card));
          if (r.ok) {
            add.savedId = r.value.typeId;
            this.notify();
          }
          return r;
        },
        saved: (added) => ({ reply: added.month, draw: optimistic ? (m) => withAdded(m, card, added.typeId) : undefined }),
      });
      result = r.ok ? { ok: true, value: r.value.typeId } : r;
      return r;
    } finally {
      // Last, so a waiting write finds the saved card in the months.
      add.settled = true;
      add.finish(result);
    }
  }

  // ---------- Names and labels. A pending card's id is fine here and in `remove`: they wait for its add.

  /** Renames a card, in every month (its label keeps its name). Not optimistic: the form stays open for a name that's taken. */
  rename(typeId: string, name: string, month: string): Promise<ApiResult<BillCard>> {
    return this.update(typeId, { name, month }, (c, saved) => ({ ...c, name: saved.name }));
  }

  /**
   * Ties a bill card to a label, or clears it. The card shows the new label at once and goes back if the server says no.
   * The card in the answer says from when the label counts (`labelFrom`; pass it to `billLabelSaved`).
   */
  setLabel(typeId: string, label: { id: string; name: string } | null, month?: string): Promise<ApiResult<BillCard>> {
    const body = label ? { labelId: label.id, month } : { clearLabel: true, month };
    return this.update(typeId, body, withLabelOf, (c) => ({ ...c, labelId: label?.id ?? null, labelName: label?.name ?? null, labelFrom: null }));
  }

  /** Makes the label called [name] (or uses the one there is) and ties the card to it, in one step. Not optimistic: it has no id yet. */
  async createLabel(typeId: string, name: string, month: string): Promise<ApiResult<BillCard>> {
    const { session } = this;
    const r = await this.update(typeId, { newLabelName: name, month }, withLabelOf);
    // The label list doesn't know the new one yet.
    if (r.ok && session === this.session) void this.qc.invalidateQueries({ queryKey: ["labels"] });
    return r;
  }

  /** [changed]: the card in each loaded month, given the server's copy (which has no month's amount). */
  private update(typeId: string, body: components["schemas"]["BillTypeUpdate"], changed: (c: BillCard, saved: BillCard) => BillCard, now?: (c: BillCard) => BillCard) {
    const { api } = this;
    return this.write<BillCard>({
      typeId,
      draw: now && this.onCard(typeId, now),
      send: (id) => call(api.PATCH("/v1/bill-types/{id}", { params: { path: { id }, query: { today: localToday() } }, body })),
      saved: (card) => ({ draw: this.onCard(card.typeId, (c) => changed(c, card)) }),
    });
  }

  // ---------- Removing and Undo

  /** Takes a card off the screen from [month] on, at once; earlier months keep it. */
  async remove(typeId: string, month: string): Promise<ApiResult<BillRemoval>> {
    const session = this.begin();
    const { api } = this;
    const places = new Map<string, { index: number; card: BillCard }>();
    for (const m of this.loaded()) {
      const card = m.month >= month ? this.findCard(m, typeId) : undefined;
      if (card) places.set(m.month, { index: m.cards.indexOf(card), card });
    }
    const name = [...places.values()][0]?.card.name ?? this.adds.get(typeId)?.name ?? "";
    const gone: Draw = (m) => (m.month >= month && this.findCard(m, typeId) ? billMonthWithCards(m, m.cards.filter((c) => !this.isCard(typeId, c))) : m);
    let id = typeId;
    const r = await this.write({
      typeId,
      draw: gone,
      send: (real) => {
        id = real;
        // The card may be one whose add got no answer. Its `createId` would find the removed card again and add nothing.
        // Dropped as the remove goes out, as its answer can get lost too. A card that's still there refuses its name.
        this.unanswered.clear();
        return call(api.POST("/v1/bill-types/{id}/remove", { params: { path: { id }, query: { today: localToday() } }, body: { month } }));
      },
      saved: (v) => ({ reply: v.month, draw: gone }),
    });
    if (!r.ok) return r;
    for (const [m, p] of places) places.set(m, { ...p, card: { ...p.card, typeId: id } });
    const { previous } = r.value;
    return { ok: true, value: this.handOut({ typeId: id, cardName: name, month, canUndo: previous !== null, previous, places }, session) };
  }

  /** Undo of a [remove]: the card is back as it was, or an error says what changed since. */
  async undoRemove(removal: BillRemoval): Promise<ApiResult<BillMonth>> {
    const { api } = this;
    const { typeId, month, previous, places } = removal;
    if (this.handedOut.get(removal) !== this.begin()) return SIGNED_OUT;
    if (!previous) return { ok: false, error: fromCode(409, "undo_changed", null) };
    const back: Draw = (m) => {
      const place = places.get(m.month);
      return !place || this.findCard(m, typeId) ? m : billMonthWithCards(m, [...m.cards.slice(0, place.index), place.card, ...m.cards.slice(place.index)]);
    };
    return this.write<BillMonth>({
      draw: back,
      send: (id) => call(api.POST("/v1/bill-types/{id}/restore", { params: { path: { id }, query: { today: localToday() } }, body: { month, previous } })),
      typeId,
      saved: (reply) => ({ reply, draw: back }),
    });
  }

  // ---------- Suggestions

  /** Hides one suggestion for the household, or all of them (null), at once. [month]: whose suggestions are on screen. */
  async hideSuggestions(month: string, key: string | null): Promise<ApiResult<HiddenBillSuggestions>> {
    const session = this.begin();
    const { api } = this;
    const hides = (s: BillSuggestion) => key === null || s.key === key;
    const before = new Map(this.loaded().map((m) => [m.month, m.suggestions] as const));
    const gone: Draw = (m) => (m.suggestions.some(hides) ? { ...m, suggestions: m.suggestions.filter((s) => !hides(s)), canRestoreSuggestions: true } : m);
    const r = await this.write({
      draw: gone,
      send: () => call(api.POST("/v1/bill-suggestions/dismiss", { body: key === null ? { all: true } : { keys: [key] } })),
      saved: () => ({ draw: gone }),
    });
    if (!r.ok) return r;
    return { ok: true, value: this.handOut({ month, suggestions: (before.get(month) ?? []).filter(hides), all: key === null, before }, session) };
  }

  /**
   * Undo of a [hideSuggestions], at once and in their old places; or every hidden suggestion (null: "Show suggestions"),
   * which shows when the months refetch, as only the server knows what was hidden.
   */
  async restoreSuggestions(hidden: HiddenBillSuggestions | null): Promise<ApiResult<null>> {
    if (hidden && this.handedOut.get(hidden) !== this.begin()) return SIGNED_OUT;
    const { api } = this;
    const keys = hidden?.suggestions.map((s) => s.key) ?? null;
    if (keys?.length === 0) return { ok: true, value: null };
    const back: Draw | undefined =
      hidden && keys
        ? (m) => {
            const was = hidden.before.get(m.month) ?? [];
            const old = was.filter((s) => keys.includes(s.key) || m.suggestions.some((n) => n.key === s.key));
            return { ...m, suggestions: [...old, ...m.suggestions.filter((s) => !was.some((w) => w.key === s.key))] };
          }
        : undefined;
    const r = await this.write({
      draw: back,
      send: () => call(api.POST("/v1/bill-suggestions/restore", { body: keys ? { keys } : { all: true } })),
      saved: () => ({ draw: back }),
    });
    return r.ok ? { ok: true, value: null } : r;
  }

  // ---------- Amounts

  /**
   * Sets one card's amount for [month] (`PUT /v1/bills/{month}/types/{id}`), or with null removes the bill amount typed
   * in for it (`DELETE`). The card, its total and Left show the new amount at once and go back if the server says no.
   */
  setAmount(typeId: string, month: string, cents: number | null): Promise<ApiResult<BillMonth>> {
    const { api } = this;
    const draw: Draw = (m) => {
      const card = m.month === month ? this.findCard(m, typeId) : undefined;
      return card ? billMonthWithAmount(m, card.typeId, cents) : m;
    };
    return this.write<BillMonth>({
      typeId,
      draw,
      send: (id) => {
        const params = { params: { path: { month, id }, query: { today: localToday() } } };
        return cents === null ? call(api.DELETE("/v1/bills/{month}/types/{id}", params)) : call(api.PUT("/v1/bills/{month}/types/{id}", { ...params, body: { amountCents: cents } }));
      },
      saved: (reply) => ({ reply, draw }),
    });
  }

  /** Sets [month]'s "Balance before", or with null clears it. The balance and Left show at once and go back if the server says no. */
  setBalance(month: string, cents: number | null): Promise<ApiResult<BillMonth>> {
    const { api } = this;
    const draw: Draw = (m) => (m.month === month ? billMonthWithBalance(m, cents) : m);
    return this.write<BillMonth>({
      draw,
      send: () => call(api.PUT("/v1/bills/{month}/balance", { params: { path: { month }, query: { today: localToday() } }, body: { balanceBeforeCents: cents } })),
      saved: (reply) => ({ reply, draw }),
      refetch: "charts",
    });
  }

  // ---------- Walkthrough

  /** The walkthrough was closed: `useMe` has it as seen at once. A save that fails is sent once more after the next month loads; show no error. */
  async markWalkthroughSeen(): Promise<void> {
    const session = this.begin();
    addSeenGuide(this.qc, BILLS_GUIDE_KEY);
    this.qc.setQueryData<Me>(accountKeys.me, (me) => me && withSeenGuides(this.qc, me));
    let saved = false;
    try {
      saved = (await this.saveGuide()).ok;
    } finally {
      if (!saved && session === this.session) this.guideUnsaved = true;
    }
  }

  private saveGuide() {
    return call(this.api.PUT("/v1/me/guides/{guide}", { params: { path: { guide: BILLS_GUIDE_KEY } } }));
  }

  private saveGuideAgain() {
    if (!this.guideUnsaved) return;
    this.guideUnsaved = false;
    void this.saveGuide();
  }
}

/** Two adds of the same card: same values, whatever their `createId`. */
const addKey = (c: Omit<NewBillCard, "createId" | "pendingId">): string => JSON.stringify([c.month, c.kind, c.name, c.amountCents, c.suggestionKey]);

const withLabelOf = (c: BillCard, saved: BillCard): BillCard => ({ ...c, labelId: saved.labelId, labelName: saved.labelName, labelFrom: saved.labelFrom });

/**
 * [card] as [typeId], from its month on, in place of its suggestion. A month that has a card with the name already (the
 * server saved it, or someone in the family did) keeps that one.
 */
function withAdded(m: BillMonth, card: NewBillCard, typeId: string): BillMonth {
  if (m.month < card.month) return m;
  const rest = m.suggestions.some((s) => s.key === card.suggestionKey) ? { ...m, suggestions: m.suggestions.filter((s) => s.key !== card.suggestionKey) } : m;
  const key = billNameKey(card.name);
  if (m.cards.some((c) => billNameKey(c.name) === key && (c.endMonth === null || c.endMonth > m.month))) return rest;
  const { name, kind, amountCents } = card;
  const added: BillCard = { typeId, name, kind, amountCents, payee: null, paid: false, source: null, labelId: null, labelName: null, endMonth: null, labelFrom: null };
  const at = kind === "bill" ? m.cards.filter((c) => c.kind === "bill").length : m.cards.length;
  return billMonthWithCards(rest, [...m.cards.slice(0, at), added, ...m.cards.slice(at)]);
}
