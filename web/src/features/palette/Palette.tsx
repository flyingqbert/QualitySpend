"use client";

import { useQuery } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { unwrap } from "@/api/client";
import { useApi } from "@/auth/SessionProvider";
import { useGoals } from "@/data/goals";
import { useSyncAll } from "@/data/overview";
import { useRuleWriter } from "@/data/rules";
import { useCategories } from "@/data/transactions";
import { formatMoney, goalRowDisplay, isSplit, overviewSyncResult, rulesRanText, UNCATEGORIZED_NAME, weekdayDate } from "@/display";
import { sendIntent } from "@/shell/intents";
import { useTheme } from "@/shell/theme";
import { useToast } from "@/ui";
import { CommandMenu, type CommandGroup, type CommandItem } from "@/ui/components/CommandMenu";
import { Sheet } from "@/ui/components/Sheet";
import { useShortcuts } from "@/ui/shortcuts";
import { filterCommands, GROUP_TITLES, paletteCommands, SEARCH_LIMIT, SEARCH_MIN_CHARS, transactionsHref, type PaletteAction, type PaletteGroupId } from "./commands";

/** How long typing pauses before the server search runs. */
export const SEARCH_DEBOUNCE_MS = 200;

const PALETTE = {
  title: "Jump to",
  field: "Search screens, actions and transactions",
  placeholder: "Screen, action or merchant",
  searching: "Searching transactions…",
  noTransactions: (q: string) => `No transactions match “${q}”.`,
  allResults: (q: string) => `All transactions matching “${q}”`,
  empty: (q: string) => `Nothing matches “${q}”.`,
  results: (n: number) => (n === 1 ? "1 result" : `${n} results`),
  syncing: "Syncing…",
  running: "Running rules…",
};

/**
 * The command palette (PLAN §2, P5; Cmd/Ctrl+K or "Jump to…"): screens, common actions and a server search of
 * transactions in one list. Loaded on first use (its own chunk). It stays mounted once loaded, so a sync or Run all
 * rules started here finishes and reports even though the dialog has closed.
 *
 * The chosen command runs after the dialog has closed: a screen gets focus on its `main` (screen readers start on the
 * new page); an action that opens a dialog there (Add rule, Add money) does so on that screen; anything else returns
 * focus to where it was.
 */
export function Palette({ open, onOpenChange, onHelp }: { open: boolean; onOpenChange: (open: boolean) => void; onHelp: () => void }) {
  const router = useRouter();
  const toast = useToast();
  const { setTheme } = useTheme();
  const sync = useSyncAll();
  const rules = useRuleWriter();
  const chosen = useRef<PaletteAction | null>(null);

  const go = (href: string) => {
    router.push(href);
    document.getElementById("main")?.focus();
  };

  const perform = (a: PaletteAction) => {
    switch (a.kind) {
      case "go":
        return go(a.href);
      case "openTransaction":
        return go(transactionsHref(a.search, a.id));
      case "searchAll":
        return go(transactionsHref(a.search));
      case "addRule":
        sendIntent({ kind: "addRule" });
        return go("/rules/");
      case "addMoney":
        sendIntent({ kind: "addMoney", goalId: a.goalId });
        return go(`/budgets/?view=saving&goal=${encodeURIComponent(a.goalId)}`);
      case "sync":
        toast.show({ message: PALETTE.syncing });
        return void sync.mutateAsync().then(
          (t) => toast.show({ message: overviewSyncResult(t.added) }),
          (e: { readMessage: string }) => toast.show({ message: e.readMessage }),
        );
      case "runAllRules":
        toast.show({ message: PALETTE.running });
        return void rules.applyAll().then((r) => toast.show({ message: r.ok ? rulesRanText(r.value.updated) : r.error.message }));
      case "theme":
        return setTheme(a.theme);
      case "help":
        return onHelp();
    }
  };

  const onCloseAutoFocus = (e: Event) => {
    const a = chosen.current;
    chosen.current = null;
    if (!a) return;
    const moves = a.kind === "go" || a.kind === "openTransaction" || a.kind === "searchAll" || a.kind === "addRule" || a.kind === "addMoney";
    if (moves) e.preventDefault();
    // After Radix has finished closing (and put focus back, for the rest): a dialog opened now isn't fought over.
    window.setTimeout(() => perform(a), 0);
  };

  return (
    <Sheet open={open} onOpenChange={onOpenChange} title={PALETTE.title} variant="command" onCloseAutoFocus={onCloseAutoFocus}>
      <PaletteBody
        onRun={(a) => {
          chosen.current = a;
          onOpenChange(false);
        }}
      />
    </Sheet>
  );
}

/** The open palette: mounted only while open, so it starts empty every time. */
function PaletteBody({ onRun }: { onRun: (a: PaletteAction) => void }) {
  const api = useApi();
  const { theme } = useTheme();
  const [lettersOn] = useShortcuts();
  const goals = useGoals().data;
  const categories = useCategories().data;
  const [query, setQuery] = useState("");
  const [debounced, setDebounced] = useState("");
  useEffect(() => {
    const t = window.setTimeout(() => setDebounced(query.trim()), SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(t);
  }, [query]);

  const typed = query.trim();
  const searching = debounced.length >= SEARCH_MIN_CHARS;
  const found = useQuery({
    queryKey: ["paletteSearch", debounced],
    enabled: searching,
    staleTime: 30_000,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/transactions", { params: { query: { search: debounced, limit: SEARCH_LIMIT } }, signal })),
  });

  const commands = useMemo(
    () =>
      paletteCommands({
        goals: (goals ?? [])
          .filter((g) => g.status === "active" || g.status === "reached")
          .map((g) => {
            const d = goalRowDisplay(g);
            return { id: g.id, name: g.name, detail: `${d.savedText} ${d.ofText}` };
          }),
        theme,
        lettersOn,
      }),
    [goals, theme, lettersOn],
  );

  const actions = new Map<string, PaletteAction>();
  const item = (id: string, a: PaletteAction, rest: Omit<CommandItem, "id">): CommandItem => {
    actions.set(id, a);
    return { id, ...rest };
  };

  const matched = filterCommands(commands, typed);
  const groups: CommandGroup[] = (["go", "actions", "appearance"] as PaletteGroupId[]).map((g) => ({
    id: g,
    title: GROUP_TITLES[g],
    items: matched.filter((c) => c.group === g).map((c) => item(c.id, c.action, { title: c.title, detail: c.detail, icon: c.icon, hint: c.hint, current: c.current })),
  }));

  let searchStatus: string | null = null;
  if (typed.length >= SEARCH_MIN_CHARS) {
    const fresh = debounced === typed && found.data && !found.isPlaceholderData;
    const rows = fresh ? found.data!.items.slice(0, SEARCH_LIMIT) : [];
    const names = new Map((categories ?? []).map((c) => [c.id, c.name]));
    const items = rows.map((t) =>
      item(`tx:${t.id}`, { kind: "openTransaction", id: t.id, search: typed }, {
        title: t.merchant,
        detail: `${weekdayDate(t.date)} · ${isSplit(t) ? "Split" : t.categoryId ? (names.get(t.categoryId) ?? UNCATEGORIZED_NAME) : UNCATEGORIZED_NAME}`,
        trailing: formatMoney(t.amountCents),
        icon: "Transactions",
      }),
    );
    if (items.length) items.push(item("tx:all", { kind: "searchAll", search: typed }, { title: PALETTE.allResults(typed), icon: "Search" }));
    if (!fresh) searchStatus = debounced === typed && found.error ? found.error.readMessage : PALETTE.searching;
    else if (!items.length) searchStatus = PALETTE.noTransactions(typed);
    groups.push({ id: "transactions", title: GROUP_TITLES.transactions, items, ...(searchStatus ? { status: searchStatus } : {}) });
  }
  const count = groups.reduce((n, g) => n + g.items.length, 0);
  const resultsText = searchStatus === PALETTE.searching && count === 0 ? PALETTE.searching : PALETTE.results(count);

  return (
    <CommandMenu
      label={PALETTE.field}
      placeholder={PALETTE.placeholder}
      query={query}
      onQueryChange={setQuery}
      groups={groups}
      onRun={(i) => {
        const a = actions.get(i.id);
        if (a) onRun(a);
      }}
      emptyText={PALETTE.empty(typed)}
      resultsText={resultsText}
    />
  );
}
