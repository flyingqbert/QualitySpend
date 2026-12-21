import type { components } from "../../src/api/schema";
import { BILL_LABEL_MAX, BILL_NAME_MAX, billNameKey } from "../../src/display/billsSetup";
import { monthTitle } from "../../src/display/dates";

/**
 * The server's Bills rules (design/bills-setup/plan.md §2) in memory, for vitest and Playwright: the TypeScript twin of
 * `:shared` FakeBillsServer. It answers every call in test/golden/bills-rules.json as the real server did
 * (billsServer.test.ts); when the rules change, that file changes first. Ids made here are "new-1", "new-label-1".
 *
 * Each `new FakeBillsServer(…)` has its own state (the start is copied): make one per test. Not app code.
 */

type Schemas = components["schemas"];
type Kind = "bill" | "withholding";
type BillCardDto = Schemas["BillCardDto"];
type BillMonthDto = Schemas["BillMonthDto"];

/** A stored card. [startMonth] null: an old import, shown only in months with an amount or the one after. */
export interface FakeBillCard {
  id: string;
  name: string;
  kind: Kind;
  position: number;
  labelId: string | null;
  /** The first month the label counts for; null: every month. */
  labelFrom: string | null;
  startMonth: string | null;
  /** The first month it's gone; null: not removed. */
  endMonth: string | null;
}

export interface FakeBillsStart {
  labels?: readonly { id: string; name: string }[];
  cards?: readonly FakeBillCard[];
  /** Stored amounts: imported, or typed by hand. */
  entries?: readonly { typeId: string; month: string; amountCents: number; payee: string | null; typed: boolean; paid?: boolean }[];
  /** A month's posted transactions with a label, added up. */
  labeledSums?: readonly { labelId: string; month: string; amountCents: number; payee: string | null }[];
  balances?: readonly { month: string; balanceBeforeCents: number }[];
  /** Suggestions already hidden, by key. */
  hidden?: readonly string[];
  /** The server's own date: a client's `today` that's missing, or more than 2 days off it, is ignored. */
  date?: string;
}

export interface FakeReply {
  status: number;
  /** null for a 204. */
  body: unknown;
}

interface Entry {
  cents: number;
  payee: string | null;
  typed: boolean;
  paid: boolean;
}
interface Value {
  cents: number;
  payee: string | null;
  paid: boolean;
  source: NonNullable<BillCardDto["source"]>;
}
interface Data {
  cards: FakeBillCard[];
  labels: { id: string; name: string }[];
  /** Card id → month → its amount. */
  entries: Map<string, Map<string, Entry>>;
  balances: Map<string, number>;
  hidden: Set<string>;
  created: Map<string, { typeId: string; result: "new" | "back" }>;
}

const SUGGESTIONS: readonly (Schemas["BillSuggestionDto"] & { words: readonly string[] })[] = [
  { key: "electricity", name: "Electricity", words: ["electric", "electricity"] },
  { key: "water", name: "Water/Sewer", words: ["water", "sewer"] },
  { key: "gas", name: "Gas", words: ["gas"] },
  { key: "internet", name: "Internet", words: ["internet", "wifi"] },
  { key: "tv", name: "TV", words: ["tv", "cable"] },
  { key: "phone", name: "Phone", words: ["phone", "mobile"] },
  { key: "trash", name: "Trash", words: ["trash", "waste", "garbage"] },
  { key: "insurance", name: "Insurance", words: ["insurance"] },
];
const KEYS: readonly string[] = SUGGESTIONS.map((s) => s.key);
const matches = (words: readonly string[], cardName: string) =>
  cardName
    .toLowerCase()
    .split(/[^\p{L}\p{N}]+/u)
    .some((w) => words.includes(w));

class Refusal extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly field: string | null = null,
  ) {
    super(message);
  }
}
const bad = (message: string, field?: string): never => {
  throw new Refusal(400, "bad_request", message, field);
};
const missing = (what: string): never => {
  throw new Refusal(404, "not_found", `${what} not found`);
};
const conflict = (code: string, message: string, field?: string): never => {
  throw new Refusal(409, code, message, field);
};
const removed = () => conflict("card_removed", "This card was removed, so it can't be changed.");

const plus = (month: string, n: number): string => {
  const [y, m] = month.split("-").map(Number) as [number, number];
  return new Date(Date.UTC(y, m - 1 + n, 1)).toISOString().slice(0, 7);
};
const days = (date: string) => Date.parse(`${date}T00:00:00Z`) / 86_400_000;
const clean = (raw: string, max: number) => {
  const name = raw.trim().replace(/[ \t\n\v\f\r]+/g, " ");
  return name !== "" && name.length <= max ? name : null;
};

const live = (c: FakeBillCard, m: string) => c.endMonth === null || m < c.endMonth;
const permanent = (c: FakeBillCard, m: string) => c.startMonth !== null && c.startMonth <= m;
const byPosition = (a: FakeBillCard, b: FakeBillCard) => a.position - b.position;
/** The one with the latest `endMonth`; a tie: the lowest position. */
const latestEnded = (cards: readonly FakeBillCard[]): FakeBillCard | null =>
  cards
    .filter((c) => c.endMonth !== null)
    .sort(byPosition)
    .reduce<FakeBillCard | null>((best, c) => (best === null || c.endMonth! > best.endMonth! ? c : best), null);

export class FakeBillsServer {
  private data: Data;
  private readonly sums: NonNullable<FakeBillsStart["labeledSums"]>;
  private readonly date: string;
  private madeCards = 0;
  private madeLabels = 0;

  constructor(start: FakeBillsStart = {}) {
    const entries: Data["entries"] = new Map();
    for (const { typeId, month, amountCents, payee, typed, paid } of start.entries ?? []) {
      if (!entries.has(typeId)) entries.set(typeId, new Map());
      entries.get(typeId)!.set(month, { cents: amountCents, payee, typed, paid: paid ?? false });
    }
    this.data = structuredClone({
      cards: [...(start.cards ?? [])],
      labels: [...(start.labels ?? [])],
      entries,
      balances: new Map((start.balances ?? []).map((b) => [b.month, b.balanceBeforeCents])),
      hidden: new Set(start.hidden),
      created: new Map(),
    });
    this.sums = structuredClone(start.labeledSums ?? []);
    this.date = start.date ?? "2026-12-20";
  }

  /** The labels there are now, with the ones made here (`GET /v1/labels`). */
  get labels(): { id: string; name: string }[] {
    return structuredClone(this.data.labels);
  }

  /** Answers one call ([path] with its query), or null for a path that isn't Bills'. A refused call changes nothing. */
  handle(method: string, path: string, body: unknown = null): FakeReply | null {
    const before = structuredClone(this.data);
    try {
      const reply = this.route(method, new URL(path, "http://fake"), (body ?? {}) as Record<string, unknown>);
      // A copy, so nothing outside can change what's stored.
      return reply && structuredClone(reply);
    } catch (e) {
      if (!(e instanceof Refusal)) throw e;
      this.data = before;
      return { status: e.status, body: { code: e.code, message: e.message, field: e.field } };
    }
  }

  private route(method: string, url: URL, body: Record<string, unknown>): FakeReply | null {
    const at = (pattern: RegExp) => pattern.exec(url.pathname)?.slice(1).map(decodeURIComponent);
    const ok = (value: unknown): FakeReply => ({ status: 200, body: value });
    const today = this.trusted(url.searchParams.get("today"));
    const call = `${method} ${url.pathname}`;

    if (call === "POST /v1/bill-suggestions/dismiss" || call === "POST /v1/bill-suggestions/restore") {
      const hide = call.endsWith("dismiss");
      for (const key of this.keys(body as Schemas["BillSuggestionsRequest"])) {
        if (hide) this.data.hidden.add(key);
        else this.data.hidden.delete(key);
      }
      return { status: 204, body: null };
    }

    const [typeId, action] = at(/^\/v1\/bill-types\/([^/]+)(?:\/(chart|remove|restore))?$/) ?? [];
    if (typeId !== undefined) {
      if (method === "GET" && action === "chart") return ok(this.chart(typeId, url.searchParams.get("month") ?? today.slice(0, 7)));
      if (method === "POST" && action === "remove") return ok(this.remove(typeId, (body as Schemas["RemoveBillTypeRequest"]).month, today));
      if (method === "POST" && action === "restore") return ok(this.restore(typeId, body as Schemas["RestoreBillTypeRequest"], today));
      if (method === "PATCH" && url.pathname === `/v1/bill-types/${encodeURIComponent(typeId)}`) return ok(this.update(typeId, body as Schemas["BillTypeUpdate"], today));
      return null;
    }

    const [month, part, id] = at(/^\/v1\/bills\/(\d{4}-\d{2})(?:\/(balance|types)(?:\/([^/]+))?)?$/) ?? [];
    if (month === undefined) return null;
    if (method === "GET" && url.pathname === `/v1/bills/${month}`) return ok(this.month(month, today));
    if (method === "PUT" && url.pathname === `/v1/bills/${month}/balance`) {
      const cents = (body as Schemas["BillBalanceUpdate"]).balanceBeforeCents ?? null;
      if (cents === null) this.data.balances.delete(month);
      else this.data.balances.set(month, cents);
      return ok(this.month(month, today));
    }
    if (method === "POST" && url.pathname === `/v1/bills/${month}/types`) return this.create(month, body as Schemas["CreateBillTypeRequest"], today);
    if (part === "types" && id !== undefined && (method === "PUT" || method === "DELETE")) {
      const c = this.card(id);
      if (!live(c, month)) missing("Bill");
      if (method === "PUT") {
        const { amountCents } = body as Schemas["BillAmountUpdate"];
        if (amountCents < 0) bad("Enter an amount of $0 or more.", "amountCents");
        this.saveAmount(c, month, amountCents);
      } else if (c.kind === "bill" && this.entry(id, month)?.typed) this.data.entries.get(id)!.delete(month);
      return ok(this.month(month, today));
    }
    return null;
  }

  // ---------- Reading

  /** The client's date if it parses and is within 2 days of the server's, else the server's. */
  private trusted(today: string | null): string {
    if (today === null || !/^\d{4}-\d{2}-\d{2}$/.test(today)) return this.date;
    // Not "at most 2", so an impossible date (NaN) isn't trusted either.
    return Math.abs(days(today) - days(this.date)) <= 2 ? today : this.date;
  }

  private cards(): FakeBillCard[] {
    const order = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);
    return [...this.data.cards].sort((a, b) => Number(a.kind === "withholding") - Number(b.kind === "withholding") || byPosition(a, b) || order(a.name, b.name) || order(a.id, b.id));
  }
  private card(id: string): FakeBillCard {
    return this.data.cards.find((c) => c.id === id) ?? missing("Bill");
  }
  private entry(id: string, m: string): Entry | undefined {
    return this.data.entries.get(id)?.get(m);
  }
  private labelName(id: string | null): string | null {
    return this.data.labels.find((l) => l.id === id)?.name ?? null;
  }

  private sum(c: FakeBillCard, m: string): Value | null {
    if (c.kind !== "bill" || c.labelId === null || (c.labelFrom !== null && m < c.labelFrom)) return null;
    const posted = this.sums.filter((s) => s.labelId === c.labelId && s.month === m);
    if (posted.length === 0) return null;
    const largest = posted.reduce((a, b) => (b.amountCents > a.amountCents ? b : a));
    return { cents: posted.reduce((total, s) => total + s.amountCents, 0), payee: largest.payee, paid: true, source: "label" };
  }

  /** A card's amount in a month, whether or not the card is on the screen then. */
  private value(c: FakeBillCard, m: string): Value | null {
    const from = (e: Entry | undefined, source: Value["source"], paid = e?.paid ?? false): Value | null => (e ? { cents: e.cents, payee: e.payee, paid, source } : null);
    const own = this.entry(c.id, m);
    if (c.kind === "withholding") {
      const set = this.withholdingMonth(m);
      if (set === null) return null;
      return set === m ? from(own, "entry") : from(this.entry(c.id, set), "carried", false);
    }
    return own && !own.typed ? from(own, "entry") : (this.sum(c, m) ?? from(own, "manual"));
  }

  /** The latest month up to [m] with a withholding set of its own. */
  private withholdingMonth(m: string): string | null {
    const months = this.data.cards.filter((c) => c.kind === "withholding").flatMap((c) => [...(this.data.entries.get(c.id)?.keys() ?? [])]);
    return months.filter((x) => x <= m).sort().at(-1) ?? null;
  }

  private isShown(c: FakeBillCard, m: string): boolean {
    return live(c, m) && (permanent(c, m) || this.value(c, m) !== null || this.value(c, plus(m, -1)) !== null);
  }

  private dto(c: FakeBillCard, v: Value | null = null): BillCardDto {
    return {
      typeId: c.id,
      name: c.name,
      kind: c.kind,
      amountCents: v?.cents ?? null,
      payee: v?.payee ?? null,
      paid: v?.paid ?? false,
      source: v?.source ?? null,
      labelId: c.labelId,
      labelName: this.labelName(c.labelId),
      endMonth: c.endMonth,
      labelFrom: c.labelId === null ? null : c.labelFrom,
    };
  }

  private month(m: string, today: string): BillMonthDto {
    const thisMonth = today.slice(0, 7);
    const here = this.data.cards.filter((c) => live(c, m) && permanent(c, m));
    const offered = m === thisMonth || m === plus(thisMonth, 1) ? SUGGESTIONS.filter((s) => !here.some((c) => matches(s.words, c.name))) : [];
    const cards = this.cards()
      .filter((c) => this.isShown(c, m))
      .map((c) => this.dto(c, this.value(c, m)));
    const total = (kind: Kind) => cards.reduce((sum, c) => (c.kind === kind ? sum + (c.amountCents ?? 0) : sum), 0);
    const balanceBeforeCents = this.data.balances.get(m) ?? null;
    const labels = [...new Set(this.cards().flatMap((c) => (c.labelId === null ? [] : [c.labelId])))];
    return {
      month: m,
      cards,
      balanceBeforeCents,
      billsTotalCents: total("bill"),
      withholdingTotalCents: total("withholding"),
      leftCents: balanceBeforeCents === null ? null : balanceBeforeCents - total("bill") - total("withholding"),
      suggestions: offered.filter((s) => !this.data.hidden.has(s.key)).map(({ key, name }) => ({ key, name })),
      canRestoreSuggestions: offered.some((s) => this.data.hidden.has(s.key)),
      labelUse: labels.flatMap((labelId) => {
        const { inUse, source } = this.pick(labelId, m, null);
        const use = (c: FakeBillCard, taken: boolean) => ({ labelId, typeId: c.id, cardName: c.name, inUse: taken });
        return inUse.length > 0 ? inUse.map((c) => use(c, true)) : source ? [use(source, false)] : [];
      }),
    };
  }

  /** §2.8: the 12 months up to [to], by the card's label. */
  private chart(typeId: string, to: string): Schemas["BillHistoryDto"] {
    const card = this.card(typeId);
    const points = Array.from({ length: 12 }, (_, i) => {
      const month = plus(to, i - 11);
      const [from, v] = this.chartValue(card, month) ?? [];
      return { month, amountCents: v?.cents ?? null, payee: v?.payee ?? null, cardName: from && billNameKey(from.name) !== billNameKey(card.name) ? from.name : null };
    });
    const real = points.flatMap((p) => (p.amountCents !== null && p.amountCents > 0 ? [p.amountCents] : []));
    const { labelId, endMonth } = card;
    const next =
      labelId === null || endMonth === null
        ? undefined
        : this.holders(labelId, card.id)
            .filter((c) => c.labelFrom !== null && c.labelFrom >= endMonth)
            .sort((a, b) => (a.labelFrom! < b.labelFrom! ? -1 : a.labelFrom! > b.labelFrom! ? 1 : byPosition(a, b)))[0];
    return {
      points,
      averageCents: real.length === 0 ? null : Math.floor(real.reduce((a, b) => a + b, 0) / real.length),
      highCents: real.length === 0 ? null : Math.max(...real),
      lowCents: real.length === 0 ? null : Math.min(...real),
      continuesOn: next ? { cardName: next.name, month: next.labelFrom! } : null,
    };
  }

  private chartValue(c: FakeBillCard, m: string): [FakeBillCard, Value] | null {
    const own = live(c, m) ? this.value(c, m) : null;
    if (own) return [c, own];
    const { labelId, labelFrom } = c;
    if (labelId === null || labelFrom === null || m >= labelFrom) return null;
    const before = latestEnded(this.holders(labelId, c.id).filter((h) => h.endMonth !== null && h.endMonth <= labelFrom));
    return before && this.chartValue(before, m);
  }

  // ---------- Adding, renaming, labels

  private create(m: string, req: Schemas["CreateBillTypeRequest"], today: string): FakeReply {
    if (req.kind !== "bill" && req.kind !== "withholding") bad("kind must be bill or withholding", "kind");
    const name = clean(req.name, BILL_NAME_MAX) ?? bad(`Enter a name, up to ${BILL_NAME_MAX} characters.`, "name");
    const key = req.suggestionKey ?? null;
    const cents = req.amountCents ?? null;
    if (key !== null && (req.kind !== "bill" || !KEYS.includes(key))) bad("Unknown suggestion", "suggestionKey");
    if (req.kind === "bill" && cents !== null) bad("A bill is added without an amount.", "amountCents");
    if (req.kind === "withholding" && (cents === null || cents < 0)) bad("Enter an amount of $0 or more.", "amountCents");
    const again = this.data.created.get(req.createId);
    if (again) return { status: 200, body: { ...again, month: this.month(m, today) } };

    const old = this.checkName(name, req.kind, m, true, null);
    let typeId: string;
    if (old) {
      typeId = old.id;
      old.startMonth = m;
    } else {
      typeId = `new-${++this.madeCards}`;
      const position = Math.max(-1, ...this.data.cards.map((c) => c.position)) + 1;
      this.data.cards.push({ id: typeId, name, kind: req.kind, position, labelId: null, labelFrom: null, startMonth: m, endMonth: null });
    }
    const made = { typeId, result: old ? ("back" as const) : ("new" as const) };
    this.data.created.set(req.createId, made);
    if (key !== null) this.data.hidden.add(key);
    if (cents !== null) this.saveAmount(this.card(typeId), m, cents);
    return { status: 201, body: { ...made, month: this.month(m, today) } };
  }

  private update(typeId: string, req: Schemas["BillTypeUpdate"], today: string): BillCardDto {
    const m = req.month ?? today.slice(0, 7);
    const name = req.name == null ? null : (clean(req.name, BILL_NAME_MAX) ?? bad(`Enter a name, up to ${BILL_NAME_MAX} characters.`, "name"));
    const newLabel = req.newLabelName == null ? null : (clean(req.newLabelName, BILL_LABEL_MAX) ?? bad(`Label name must be 1–${BILL_LABEL_MAX} characters`, "newLabelName"));
    if (newLabel !== null && (req.labelId != null || req.clearLabel)) bad("Pick one label change.", "newLabelName");
    const card = this.card(typeId);
    const label = req.clearLabel ? null : (req.labelId ?? null);
    if (label !== null && this.labelName(label) === null) missing("Label");
    if ((label !== null || newLabel !== null) && card.kind === "withholding") bad("Withholding is set by hand, not from a label.");
    if (card.endMonth !== null && (name !== null || label !== null || newLabel !== null || req.clearLabel)) removed();
    if (name !== null && name !== card.name) {
      this.checkName(name, card.kind, m, false, typeId);
      card.name = name;
    }
    const tie = label ?? (newLabel === null ? null : this.labelNamed(newLabel));
    if (req.clearLabel) Object.assign(card, { labelId: null, labelFrom: null });
    else if (tie !== null && tie !== card.labelId) {
      const { inUse, ending, losing, source } = this.pick(tie, m, typeId);
      if (inUse[0]) conflict("label_in_use", `"${this.labelName(tie)}" already fills in ${inUse[0].name}. Pick another label.`);
      for (const c of losing) Object.assign(c, { labelId: null, labelFrom: null });
      for (const c of ending) c.endMonth = m;
      const end = source?.endMonth ?? null;
      Object.assign(card, { labelId: tie, labelFrom: end !== null && end < m ? m : end });
    }
    return this.dto(card);
  }

  /** §2.3: the old import to bring back when [adding] its name; null when the name is free. */
  private checkName(name: string, kind: Kind, m: string, adding: boolean, self: string | null): FakeBillCard | null {
    const same = this.cards().filter((c) => billNameKey(c.name) === billNameKey(name) && c.id !== self);
    const until = latestEnded(same.filter((c) => c.endMonth !== null && c.endMonth > m));
    if (until) {
      const says = `${until.name} is on your bills until ${monthTitle(until.endMonth!)}.`;
      conflict("name_until", adding ? `${says} Add it again from that month on.` : `${says} Pick another name.`, "name");
    }
    const current = same.filter((c) => c.endMonth === null).sort(byPosition);
    const taken = current.find((c) => c.kind !== kind || this.isShown(c, m));
    if (taken) conflict("duplicate_name", `You already have a card called ${taken.name}.`, "name");
    const old = current[0] ?? null;
    if (old && !adding) conflict("duplicate_name", `An older card is called ${old.name}. Pick another name, or add ${old.name} to bring it back.`, "name");
    return old;
  }

  /** §2.4: the cards that stop a pick, the old imports that end or lose the label, and the old card it's taken from. */
  private pick(label: string, m: string, by: string | null) {
    const holders = this.holders(label, by);
    const current = holders.filter((c) => c.endMonth === null);
    const losing = current.filter((c) => c.labelFrom !== null && c.labelFrom >= m);
    const ending = current.filter((c) => !losing.includes(c));
    const source = latestEnded(holders.filter((c) => !losing.includes(c)).map((c) => (c.endMonth === null ? { ...c, endMonth: m } : c)));
    return { inUse: current.filter((c) => this.showsFrom(c, m)), ending, losing, source };
  }

  /** On the screen in [m] or a later month (an amount the month before counts too). */
  private showsFrom(c: FakeBillCard, m: string): boolean {
    const since = plus(m, -1);
    return (
      c.startMonth !== null ||
      [...(this.data.entries.get(c.id)?.keys() ?? [])].some((x) => x >= since) ||
      this.sums.some((s) => s.labelId === c.labelId && s.month >= since && this.sum(c, s.month) !== null)
    );
  }

  private holders(label: string, except: string | null): FakeBillCard[] {
    return this.cards().filter((c) => c.labelId === label && c.id !== except);
  }

  private labelNamed(name: string): string {
    const old = this.data.labels.find((l) => l.name.toLowerCase() === name.toLowerCase());
    if (old) return old.id;
    const id = `new-label-${++this.madeLabels}`;
    this.data.labels.push({ id, name });
    return id;
  }

  // ---------- Removing and Undo

  private remove(typeId: string, m: string, today: string): Schemas["RemovedBillTypeDto"] {
    const c = this.card(typeId);
    if (c.endMonth !== null) {
      if (c.endMonth !== m) removed();
      return { month: this.month(m, today), previous: null };
    }
    const previous = { startMonth: c.startMonth, labelId: c.labelId, labelFrom: c.labelId === null ? null : c.labelFrom };
    const keepsLabel = c.labelId !== null && (c.labelFrom === null || c.labelFrom < m);
    c.endMonth = m;
    if (c.startMonth !== null && c.startMonth >= m) c.startMonth = null;
    if (!keepsLabel) Object.assign(c, { labelId: null, labelFrom: null });
    return { month: this.month(m, today), previous };
  }

  private restore(typeId: string, { month: m, previous }: Schemas["RestoreBillTypeRequest"], today: string): BillMonthDto {
    const label = previous.labelId ?? null;
    const from = previous.labelFrom ?? null;
    const c = this.card(typeId);
    if (c.endMonth === null) return this.month(m, today);
    if (label !== null && this.labelName(label) === null) missing("Label");
    if (c.endMonth !== m) conflict("undo_changed", `Can't undo. ${c.name} has changed since.`);
    const named = this.cards().find((o) => o.id !== typeId && billNameKey(o.name) === billNameKey(c.name) && (o.endMonth === null || o.endMonth > m));
    if (named) conflict("undo_name_taken", `Can't undo. ${named.name} is on your bills again.`);
    if (label !== null) {
      const taken = this.holders(label, typeId).find((o) => {
        const overlaps = o.endMonth === null || from === null || o.endMonth > from;
        const sharedBefore = c.labelId === label && (o.labelFrom === null || o.labelFrom < m);
        return overlaps && !sharedBefore;
      });
      if (taken) conflict("undo_label_taken", `Can't undo. "${this.labelName(label)}" now fills in ${taken.name}.`);
    }
    Object.assign(c, { endMonth: null, startMonth: previous.startMonth ?? null, labelId: label, labelFrom: label === null ? null : from });
    return this.month(m, today);
  }

  // ---------- Suggestions and amounts

  private keys({ keys = null, all = false }: Schemas["BillSuggestionsRequest"]): readonly string[] {
    if (all === (keys !== null)) bad("Send keys or all.", "keys");
    if (keys === null) return KEYS;
    if (keys.length === 0 || !keys.every((k) => KEYS.includes(k))) bad("Unknown suggestion", "keys");
    return keys;
  }

  private saveAmount(c: FakeBillCard, m: string, cents: number) {
    if (c.kind === "bill" && this.value(c, m)?.source === "label") bad("This bill's transaction has posted, so its amount comes from the transaction.");
    const { entries } = this.data;
    const put = (id: string, e: Entry) => {
      if (!entries.has(id)) entries.set(id, new Map());
      entries.get(id)!.set(m, e);
    };
    const set = c.kind === "withholding" ? this.withholdingMonth(m) : null;
    if (set !== null && set !== m) {
      // The carried set becomes this month's own. One removed from this month is copied too (hidden), for Undo.
      for (const o of this.data.cards) {
        const old = o.kind === "withholding" && (o.endMonth === null || o.endMonth >= m) ? this.entry(o.id, set) : undefined;
        if (old) put(o.id, { ...old, paid: false, typed: false });
      }
    }
    put(c.id, { cents, payee: this.entry(c.id, m)?.payee ?? null, typed: true, paid: false });
  }
}
