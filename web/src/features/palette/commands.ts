import type { IconName } from "@/ui";

/**
 * The command palette's commands (PLAN §2, P5), kept pure so they're unit-tested: what's listed, in which group, and
 * how typed words rank them. Transactions found by the server's search are added by the palette itself.
 */

export type ThemeChoice = "system" | "light" | "dark";

export type PaletteAction =
  | { kind: "go"; href: string }
  | { kind: "sync" }
  | { kind: "runAllRules" }
  | { kind: "addRule" }
  | { kind: "addMoney"; goalId: string; goalName: string }
  | { kind: "help" }
  | { kind: "theme"; theme: ThemeChoice }
  | { kind: "openTransaction"; id: string; search: string }
  | { kind: "searchAll"; search: string };

export type PaletteGroupId = "go" | "actions" | "appearance";

export interface PaletteCommand {
  id: string;
  group: PaletteGroupId;
  title: string;
  detail?: string;
  icon: IconName;
  /** Other words it's found by ("refresh" finds Sync now). */
  keywords?: readonly string[];
  action: PaletteAction;
  /** The theme in use. */
  current?: boolean;
  /** A single-key shortcut that does the same ("?"); only shown with Keyboard shortcuts on. */
  hint?: string;
}

export const GROUP_TITLES: Record<PaletteGroupId | "transactions", string> = {
  go: "Go to",
  actions: "Actions",
  appearance: "Theme",
  transactions: "Transactions",
};

/** The screens, in the sidebar's order, then the places inside them. */
const SCREENS: readonly { title: string; href: string; icon: IconName; keywords?: readonly string[] }[] = [
  { title: "Overview", href: "/", icon: "Overview", keywords: ["home", "spent", "month"] },
  { title: "Review", href: "/review/", icon: "CheckCircle", keywords: ["needs review", "triage", "categorize", "queue"] },
  { title: "Transactions", href: "/transactions/", icon: "Transactions", keywords: ["purchases", "search", "list"] },
  { title: "Budgets", href: "/budgets/", icon: "Budgets", keywords: ["spending", "categories"] },
  { title: "Saving goals", href: "/budgets/?view=saving", icon: "Savings", keywords: ["goals", "savings", "budgets"] },
  { title: "Bills", href: "/budgets/?view=bills", icon: "Note", keywords: ["cards", "budgets"] },
  { title: "Edit budgets", href: "/budgets/edit/", icon: "Edit", keywords: ["amounts", "monthly"] },
  { title: "Rules", href: "/rules/", icon: "Rules", keywords: ["automatic", "categorize"] },
  { title: "Retirement", href: "/retirement/", icon: "Calendar", keywords: ["plan", "projection", "income"] },
  { title: "Accounts", href: "/accounts/", icon: "Accounts", keywords: ["banks", "cards", "settings", "devices", "sign out", "plaid"] },
  { title: "Manage categories", href: "/categories/", icon: "Categories", keywords: ["categories", "archive", "reorder"] },
];

const THEMES: readonly { theme: ThemeChoice; title: string }[] = [
  { theme: "system", title: "Match the system theme" },
  { theme: "light", title: "Light theme" },
  { theme: "dark", title: "Dark theme" },
];

export interface CommandInputs {
  /** Goals that hold money (active or reached), with their "$1,700 of $5,000" line. */
  goals: readonly { id: string; name: string; detail: string }[];
  theme: ThemeChoice;
  /** Accounts › Keyboard shortcuts is on: single-key hints are shown. */
  lettersOn: boolean;
}

/** Every command, in display order within each group. */
export function paletteCommands({ goals, theme, lettersOn }: CommandInputs): PaletteCommand[] {
  return [
    ...SCREENS.map((s): PaletteCommand => ({ id: `go:${s.href}`, group: "go", title: s.title, icon: s.icon, keywords: s.keywords, action: { kind: "go", href: s.href } })),
    { id: "sync", group: "actions", title: "Sync now", icon: "Sync", keywords: ["refresh", "banks", "update"], action: { kind: "sync" } },
    { id: "run-rules", group: "actions", title: "Run all rules", icon: "Rules", keywords: ["apply", "re-file", "categorize"], action: { kind: "runAllRules" } },
    { id: "add-rule", group: "actions", title: "Add rule", icon: "Plus", keywords: ["new rule", "create"], action: { kind: "addRule" } },
    ...goals.map(
      (g): PaletteCommand => ({
        id: `add-money:${g.id}`,
        group: "actions",
        title: `Add money to ${g.name}`,
        detail: g.detail,
        icon: "Savings",
        keywords: ["goal", "goals", "saving", "savings", "set aside"],
        action: { kind: "addMoney", goalId: g.id, goalName: g.name },
      }),
    ),
    { id: "help", group: "actions", title: "Keyboard shortcuts", icon: "Settings", keywords: ["keys", "help", "hotkeys"], action: { kind: "help" }, ...(lettersOn ? { hint: "?" } : {}) },
    ...THEMES.map(
      (t): PaletteCommand => ({
        id: `theme:${t.theme}`,
        group: "appearance",
        title: t.title,
        icon: "Settings",
        keywords: ["theme", "appearance", "mode", t.theme],
        action: { kind: "theme", theme: t.theme },
        current: t.theme === theme,
      }),
    ),
  ];
}

const words = (s: string) => s.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);

/**
 * How well [c] matches [query] (0 = not at all): every typed word must start a word of its title or keywords (or, from
 * three letters, appear inside one); a title that starts with what was typed ranks first, then whole-word starts, then the rest.
 */
export function score(c: PaletteCommand, query: string): number {
  const typed = words(query);
  if (typed.length === 0) return 1;
  const titleWords = words(c.title);
  const all = [...titleWords, ...(c.keywords ?? []).flatMap(words)];
  let total = 0;
  for (const t of typed) {
    if (titleWords.some((w) => w.startsWith(t))) total += 3;
    else if (all.some((w) => w.startsWith(t))) total += 2;
    // Inside a word only from 3 letters ("cou" finds "Account"); two would match nearly everything.
    else if (t.length >= 3 && all.some((w) => w.includes(t))) total += 1;
    else return 0;
  }
  if (c.title.toLowerCase().startsWith(query.trim().toLowerCase())) total += 4;
  return total;
}

/** The commands that match [query], best first within each group (ties keep display order). */
export function filterCommands(commands: readonly PaletteCommand[], query: string): PaletteCommand[] {
  return commands
    .map((c, i) => ({ c, i, s: score(c, query) }))
    .filter((x) => x.s > 0)
    .sort((a, b) => b.s - a.s || a.i - b.i)
    .map((x) => x.c);
}

/** A server search runs from this many typed characters. */
export const SEARCH_MIN_CHARS = 2;
/** How many transactions the palette lists (then "All results"). */
export const SEARCH_LIMIT = 5;

/** `/transactions/?q=…` (and the row, when one was picked): the list shows what was searched. */
export function transactionsHref(search: string, id?: string): string {
  const p = new URLSearchParams({ q: search });
  if (id) p.set("tx", id);
  return `/transactions/?${p.toString()}`;
}
