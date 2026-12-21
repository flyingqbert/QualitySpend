import type { BillCardLike, BillKind, BillPointLike } from "./bills";
import { monthShort, monthTitle } from "./dates";
import { formatMoney } from "./money";

/**
 * Ports of the Bills setup part of `:shared` BillsDisplay.kt (design/bills-setup/plan.md §5, §2.8): what a card's sheet
 * offers, the label list, sentences made from names and months, the chart's old-card lines, the walkthrough and the
 * hints. Tested against test/golden/bills-setup.json.
 */

/** A card's `typeId` until the server has answered its add. */
export const BILL_PENDING_PREFIX = "pending-";
/** Just added, no answer yet: no chart to load, and no amount to type. */
export const billIsPending = (typeId: string): boolean => typeId.startsWith(BILL_PENDING_PREFIX);

// ---------- Names

/** The server's limits on a card's and a label's name. */
export const BILL_NAME_MAX = 60;
export const BILL_LABEL_MAX = 40;

/** A typed card name as it will be saved (trimmed, single spaces), or null for "Enter a name, up to 60 characters." */
export function billNameInput(text: string): string | null {
  // The server's `\s`: plain spaces, tabs and line breaks.
  const name = text.trim().replace(/[ \t\n\v\f\r]+/g, " ");
  return name !== "" && name.length <= BILL_NAME_MAX ? name : null;
}

const NAME_SPACES = /[ \t\n\v\f\r\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+/g;

/**
 * How two card names are compared: runs of spaces become one, trimmed, lowercase. A copy of the server's
 * `bill_name_key`, which is the rule: here it only decides what shows until the server answers.
 */
export const billNameKey = (name: string): string => name.replace(NAME_SPACES, " ").replace(/^ | $/g, "").toLowerCase();

// ---------- Labels

/** The label offered for a card: "Bill: Electricity", cut to the label limit (never half of an emoji). */
export function billSuggestedLabelName(cardName: string): string {
  return `Bill: ${cardName}`
    .slice(0, BILL_LABEL_MAX)
    .replace(/[\uD800-\uDBFF]$/, "")
    .trimEnd();
}

/** The Create or Use button over the label list. */
export interface BillSuggestedLabel {
  name: string;
  /** The label that exists already (Use: `setLabel`), or null to make it (Create: `createLabel`). */
  labelId: string | null;
  /** `Create "Bill: Electricity"` */
  button: string;
  /** Under Use only. */
  helper: string | null;
}

/** One label in the list. */
export interface BillLabelOption {
  labelId: string;
  name: string;
  /** "Fills in Phone", or where an old card's label comes from. */
  subtitle: string | null;
  /** Another card has it: shown as "In use", and can't be picked. */
  inUse: boolean;
  /** The card's own label. */
  current: boolean;
  /** "Bill: Phone, in use, fills in Phone" */
  accessibilityText: string;
}

/**
 * The labels to offer a bill card, in the order to show them: its own, the ones it can take, then the ones in use ("None"
 * goes before them all). [suggested] null: its label is in use, or is the card's own already.
 */
export interface BillLabelChoices {
  suggested: BillSuggestedLabel | null;
  options: BillLabelOption[];
}

export interface BillLabelUseLike {
  labelId: string;
  typeId: string;
  cardName: string;
  inUse: boolean;
}

/** `BillMonth.labelChoices`: what the label list shows for card [typeId], called [cardName], in this month. */
export function billLabelChoices(
  month: { cards: readonly { typeId: string; labelId: string | null }[]; labelUse: readonly BillLabelUseLike[] },
  typeId: string,
  cardName: string,
  labels: readonly { id: string; name: string }[],
): BillLabelChoices {
  const own = month.cards.find((c) => c.typeId === typeId)?.labelId ?? null;
  const others = month.labelUse.filter((u) => u.typeId !== typeId);
  const rank = (o: BillLabelOption) => (o.current ? 0 : o.inUse ? 2 : 1);
  const options = labels
    .map((l): BillLabelOption => {
      const taken = l.id === own ? undefined : others.find((u) => u.labelId === l.id && u.inUse);
      const old = others.find((u) => u.labelId === l.id && !u.inUse);
      const subtitle = taken ? `Fills in ${taken.cardName}` : old ? `From your old ${old.cardName} card. ${cardName}'s chart will show its past amounts.` : null;
      const accessibilityText = taken ? `${l.name}, in use, fills in ${taken.cardName}` : [l.name, subtitle].filter((x) => x !== null).join(", ");
      return { labelId: l.id, name: l.name, subtitle, inUse: taken !== undefined, current: l.id === own, accessibilityText };
    })
    .sort((a, b) => rank(a) - rank(b)); // stable: each group keeps its order
  const name = billSuggestedLabelName(cardName);
  const existing = options.find((o) => o.name.toLowerCase() === name.toLowerCase());
  let suggested: BillSuggestedLabel | null = null;
  if (!existing) suggested = { name, labelId: null, button: `Create "${name}"`, helper: null };
  else if (!existing.inUse && !existing.current)
    suggested = { name: existing.name, labelId: existing.labelId, button: `Use "${existing.name}"`, helper: existing.subtitle ?? "You already have this label." };
  return { suggested, options };
}

// ---------- Cards

/** The wire `BillCardDto` fields setup reads besides the card's own. */
export interface BillSetupCardLike extends BillCardLike {
  typeId: string;
  labelName: string | null;
  endMonth: string | null;
  labelFrom: string | null;
}

/**
 * `BillCard.actions`: what a card's sheet offers. A removed card, opened from one of its months, can only have that
 * month's amount changed. [locked]: a past month that hasn't been unlocked. A pending card can be renamed, labeled and
 * removed (the writer waits for its add); only its amount waits for the server.
 */
export function billCardActions(c: Pick<BillSetupCardLike, "typeId" | "source" | "endMonth">, locked: boolean): { amount: boolean; nameAndLabel: boolean; remove: boolean } {
  return { amount: !locked && c.source !== "label" && !billIsPending(c.typeId), nameAndLabel: c.endMonth === null, remove: !locked && c.endMonth === null };
}

export type BillIcon = "bolt" | "droplet" | "flame" | "wifi" | "tv" | "phone" | "trash" | "shield";
const ICONS = new Map<string, BillIcon>([
  ["electricity", "bolt"],
  ["water", "droplet"],
  ["gas", "flame"],
  ["internet", "wifi"],
  ["tv", "tv"],
  ["phone", "phone"],
  ["trash", "trash"],
  ["insurance", "shield"],
]);
/** A suggested bill's icon by its key; null (no icon) for one this version doesn't know. */
export const billIcon = (key: string): BillIcon | null => ICONS.get(key) ?? null;

// ---------- Sentences

/** The setup sheet's subtitle, from the add's `result` (an unknown one reads as new). */
export const billAddedText = (result: string): string => (result === "back" ? "Back, with its earlier months" : "Added to your bills");
/** The empty state's title for a past month ("No bills yet" is this month's and later ones'). */
export const billsEmptyPastMonth = (month: string): string => `No bills in ${monthTitle(month)}`;
export const billSuggestionSpoken = (name: string): string => `${name}, suggested bill`;

/**
 * Toast after a card's label was saved; [card] as `setLabel` or `createLabel` returned it, null without a label.
 * [created]: by `createLabel`. [justAdded]: in the sheet that opened by adding the card.
 */
export function billLabelSaved(card: Pick<BillSetupCardLike, "name" | "labelName" | "labelFrom">, o: { justAdded: boolean; created: boolean }): string | null {
  if (card.labelName === null) return null;
  if (o.justAdded && o.created) return `${card.name} added. Now put "${card.labelName}" on its transactions.`;
  return card.labelFrom === null ? `${card.name} now fills in from "${card.labelName}".` : `${card.name} fills in from "${card.labelName}", starting ${monthTitle(card.labelFrom)}.`;
}

export function billSuggestionsHiddenText(hidden: { suggestions: readonly { name: string }[]; all: boolean }): string {
  const [only, ...more] = hidden.suggestions;
  return only && more.length === 0 && !hidden.all ? `${only.name} suggestion hidden.` : "Suggestions hidden.";
}
export const billRemovedText = (removal: { cardName: string; month: string }): string => `${removal.cardName} removed from ${monthTitle(removal.month)} on.`;

export const billAmountFieldLabel = (month: string): string => `Amount for ${monthTitle(month)}`;
export const billRenameTitle = (cardName: string): string => `Rename ${cardName}`;
export const billRemoveTitle = (month: string): string => `Remove from ${monthTitle(month)} on`;
export const billRemoveHelp = (kind: BillKind, month: string): string =>
  kind === "bill" ? `Earlier months stay. Charges from ${monthTitle(month)} on won't count here.` : "Earlier months stay.";
/** A removed card's subtitle; null for one that isn't. */
export const billUntilText = (c: { endMonth: string | null }): string | null => (c.endMonth === null ? null : `On your bills until ${monthTitle(c.endMonth)}`);

// ---------- The chart, with an older card's months

/** False: "No amounts yet" replaces the chart. */
export const billHasAmounts = (points: readonly Pick<BillPointLike, "amountCents">[]): boolean => points.some((p) => p.amountCents !== null);

/**
 * `cardDividers()`: the indexes of the months with a line after them. An older card's months end there: the next month
 * with an amount is from a card with another name, or no later month has one.
 */
export function billCardDividers(points: readonly BillPointLike[]): number[] {
  const amounts = points.flatMap((p, i) => (p.amountCents === null ? [] : [{ i, card: p.cardName }]));
  const key = (card: string | null) => (card === null ? null : billNameKey(card));
  return amounts.flatMap(({ i, card }, n) => {
    const next = amounts[n + 1];
    // Nothing to divide after the last bar.
    const ends = next ? key(card) !== key(next.card) : card !== null && i < points.length - 1;
    return ends ? [i] : [];
  });
}

/** `spokenCaption`: the bar at [index] of [cardName]'s chart read out: "Nov 2026, $89.00, Metro Media, last month from Cable" before a divider. */
export function billSpokenCaption(points: readonly BillPointLike[], index: number, cardName: string): string {
  const p = points[index]!;
  const card = billCardDividers(points).includes(index) ? `last month from ${p.cardName ?? cardName}` : p.cardName === null ? null : `${p.cardName} card`;
  return [monthShort(p.month), p.amountCents === null ? "no amount" : formatMoney(p.amountCents), p.payee, card].filter((x) => x !== null).join(", ");
}

/** "Includes earlier amounts from Satellite and Cable." (oldest first), or null when every month is the card's own. */
export function billEarlierCardsLine(points: readonly BillPointLike[]): string | null {
  const names = new Map<string, string>();
  for (const p of points) if (p.amountCents !== null && p.cardName !== null && !names.has(billNameKey(p.cardName))) names.set(billNameKey(p.cardName), p.cardName);
  const list = [...names.values()];
  const last = list.pop();
  if (last === undefined) return null;
  return `Includes earlier amounts from ${list.length === 0 ? last : `${list.join(", ")} and ${last}`}.`;
}

export interface BillContinuesOnLike {
  cardName: string;
  month: string;
}

/** "Continues on TV from December 2026." under a removed card's chart; null when its label didn't go on. */
export function billContinuesLine(history: { continuesOn: BillContinuesOnLike | null }, cardName: string): string | null {
  const next = history.continuesOn;
  if (next === null) return null;
  const name = billNameKey(next.cardName) === billNameKey(cardName) ? `your new ${next.cardName} card` : next.cardName;
  return `Continues on ${name} from ${monthTitle(next.month)}.`;
}

// ---------- Walkthrough and hints

/** Bills' walkthrough in `MeResponse.seenGuides` and `PUT /v1/me/guides/{guide}`. */
export const BILLS_GUIDE_KEY = "bills";

/** The walkthrough opens by itself: the month and `me` are here, this person hasn't seen it, and no sheet is open. */
export function billsWalkthroughDue(month: unknown, me: { seenGuides: readonly string[] | null } | undefined, sheetOpen: boolean): boolean {
  // `seenGuides` null: an older server, which couldn't save it as seen.
  return month !== undefined && !sheetOpen && me?.seenGuides?.includes(BILLS_GUIDE_KEY) === false;
}

/** One page of "How to use Bills". [helper]: muted, under the text. */
export interface BillsGuidePage {
  title: string;
  text: string;
  helper: string | null;
}

export const BILLS_GUIDE_TITLE = "How to use Bills";
export const BILLS_GUIDE: readonly BillsGuidePage[] = [
  {
    title: "Add your bills",
    text: "Add a suggested bill, or one of your own. Its card stays every month until you remove it. Once you have cards, tap Edit next to Bills to add more.",
    helper: null,
  },
  {
    title: "Labels fill in the amount",
    text: "Give the card a label, and put that label on the bill's transactions, by hand or with a rule. When one posts, its amount fills in the card.",
    helper: null,
  },
  { title: "Type an amount while you wait", text: "Tap a card and type what you're paying. The posted transaction replaces it.", helper: null },
  {
    title: "See what's left",
    text: "Type your balance before bills. Left is that balance, minus your bills and the money you set aside under Withholding.",
    helper: "For help later, tap the info button next to a section.",
  },
];

const EXAMPLE = { suggestion: { key: "internet", name: "Internet" }, payee: "Example Net" };
const exampleCard = (amountCents: number | null, posted: boolean): BillCardLike => ({
  name: EXAMPLE.suggestion.name,
  kind: "bill",
  amountCents,
  payee: posted ? EXAMPLE.payee : null,
  paid: posted,
  source: posted ? "label" : amountCents === null ? null : "manual",
  labelId: null,
});

/** The made-up household in the walkthrough's pictures (`BillsGuideExample`). */
export const BILLS_GUIDE_EXAMPLE = {
  /** Page 1: the suggestion, and the card it becomes. */
  suggestion: EXAMPLE.suggestion,
  added: exampleCard(null, false),
  /** Page 2: the transaction, and the card it fills in. */
  payee: EXAMPLE.payee,
  category: "Utilities",
  label: billSuggestedLabelName(EXAMPLE.suggestion.name),
  amount: formatMoney(5_000),
  filledIn: exampleCard(5_000, true),
  /** Page 3: the typed amount, and the posted one that replaces it. */
  typedCaption: "You type it",
  typed: exampleCard(5_000, false),
  postedCaption: "It posts",
  posted: exampleCard(5_200, true),
  /** Page 4: balanceBefore − bills − withholding = left. */
  balanceBefore: formatMoney(100_000),
  bills: formatMoney(30_000),
  withholding: formatMoney(20_000),
  left: formatMoney(50_000),
};

/** What an ⓘ on Bills explains. */
export type BillsHint = "cards" | "withholding" | "balance";
export const BILLS_HINTS: Record<BillsHint, { title: string; paragraphs: readonly string[] }> = {
  cards: {
    title: "Bill cards",
    paragraphs: [
      "A card shows one bill's amount for the month. It stays every month until you remove it.",
      "When transactions with the card's label post, the card shows their total and a check.",
      "Until then, you can type what you're paying. The posted amount replaces it.",
      "Tap Edit to add a bill or see suggestions.",
      "Tap a card to see its last 12 months, or to rename or remove it.",
      "If you add a removed bill again, pick its old label to keep its chart.",
    ],
  },
  withholding: {
    title: "Withholding",
    paragraphs: [
      "Money you set aside from this account for later in the month, like a mortgage or a minimum balance.",
      "You type each amount. Next month starts from the same amounts until you change them.",
      "Labels and transactions never change withholding.",
      "Tap Edit to add more. Tap a card to change its amount, or to rename or remove it.",
    ],
  },
  balance: {
    title: "Balance before",
    paragraphs: [
      "Your account balance before this month's bills come out. You type it; it isn't read from your bank.",
      "Left is Balance before, minus Bills, minus Withholding.",
      "Each month has its own. Clear it to hide the math.",
    ],
  },
};
