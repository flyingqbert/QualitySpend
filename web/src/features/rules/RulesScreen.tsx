"use client";

import { useMemo, useState } from "react";
import { manageOrder, useAllCategories } from "@/data/categories";
import { useRules, useRuleWriter, type RuleWriter } from "@/data/rules";
import { useAccounts, useLabels, type Account, type Category, type Label, type Rule } from "@/data/transactions";
import { filterRuleRows, ruleConditionText, ruleMovedText, ruleRowA11y, rulesRanText, ruleSearchCountText, ruleSearchNoneText, ruleTarget, RULE_WORDS, showsRuleSearch } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { useIntent } from "@/shell/intents";
import { Button, EmptyState, ErrorState, Icon, IconButton, InlineErrorBanner, LabelChip, ListCard, ReorderList, SkeletonList, Switch, TextField, useToast } from "@/ui";
import { editorFor, NEW_RULE, type RuleEditorState } from "./ruleEditor";
import { RuleEditorSheet } from "./RuleEditorSheet";
import { RULES } from "./strings";
import styles from "./RulesScreen.module.css";

/** One row (Android `RuleRowModel`). */
export interface RuleRowModel {
  id: string;
  number: number;
  /** `Merchant contains “Holiday”` (`ruleConditionText`). */
  condition: string;
  categoryName: string | null;
  labels: string[];
  enabled: boolean;
  /** "Rule 1: Merchant contains “Holiday” to Gas & transit": the row's switch says this. */
  a11y: string;
}

/** Android `rulesUiState`'s rows: in run order, numbered from 1, with names for their category and labels. */
export function ruleRows(rules: readonly Rule[], categories: readonly Category[], labels: readonly Label[], accounts: readonly Account[]): RuleRowModel[] {
  const names = new Map(categories.map((c) => [c.id, c.name]));
  const labelNames = new Map(labels.map((l) => [l.id, l.name]));
  return [...rules]
    .sort((a, b) => a.position - b.position)
    .map((r, i) => {
      const condition = ruleConditionText(r, accounts);
      const categoryName = r.categoryId ? (names.get(r.categoryId) ?? null) : null;
      const ls = r.labelIds.flatMap((id) => {
        const n = labelNames.get(id);
        return n ? [n] : [];
      });
      return { id: r.id, number: i + 1, condition, categoryName, labels: ls, enabled: r.enabled, a11y: ruleRowA11y(i + 1, condition, ruleTarget(categoryName, ls)) };
    });
}

/**
 * Rules (`/rules/`; Android `RulesScreen`): the rules in the order they run, each with its on/off switch and Edit.
 * Add rule and Edit open the rule editor (a dialog; a bottom sheet on phones). Reorder shows Move up / Move down on each
 * row, and rows can be dragged. Run all rules re-files everything not categorized by hand. On/off, reorder and delete
 * show at once and go back if the server says no.
 */
export function RulesScreen() {
  const query = useRules();
  const categories = useAllCategories().data;
  const labels = useLabels().data;
  const accounts = useAccounts().data;
  const writer = useRuleWriter();
  const toast = useToast();
  const [reordering, setReordering] = useState(false);
  const [editor, setEditor] = useState<RuleEditorState | null>(null);
  // The command palette's Add rule.
  useIntent("addRule", () => setEditor(NEW_RULE));
  const [running, setRunning] = useState(false);
  const [announcement, setAnnouncement] = useState("");
  const rows = useMemo(() => ruleRows(query.data ?? [], categories ?? [], labels ?? [], accounts ?? []), [query.data, categories, labels, accounts]);
  const activeCategories = useMemo(() => manageOrder(categories ?? []).active, [categories]);
  // The search box (shared `showsRuleSearch` / `filterRuleRows`): rows keep their run numbers; Reorder and Run all wait for a cleared search.
  const [search, setSearch] = useState("");
  const showsSearch = !reordering && !!query.data && showsRuleSearch(rows.length, search);
  const searching = showsSearch && search.trim() !== "";
  const shown = useMemo(() => (searching ? filterRuleRows(rows, search) : rows), [searching, rows, search]);

  const setEnabled = async (id: string, enabled: boolean) => {
    const r = await writer.setEnabled(id, enabled);
    toast.show({ message: r.ok ? (enabled ? RULE_WORDS.turnedOn : RULE_WORDS.turnedOff) : r.error.message });
  };

  const runAll = async () => {
    if (running) return;
    setRunning(true);
    const r = await writer.applyAll();
    setRunning(false);
    toast.show({ message: r.ok ? rulesRanText(r.value.updated) : r.error.message });
  };

  const edit = (id: string) => {
    const r = query.data?.find((x) => x.id === id);
    if (r) setEditor(editorFor(r));
  };

  const body = (() => {
    if (!query.data) {
      return query.error ? (
        <ErrorState message={query.error.readMessage} onRetry={() => void query.refetch()} retrying={query.isFetching} />
      ) : (
        <SkeletonList rows={3} label={RULES.loading} />
      );
    }
    if (rows.length === 0) {
      return <EmptyState icon="Rules" title={RULES.emptyTitle} body={RULES.emptyBody} actionLabel={RULES.add} onAction={() => setEditor(NEW_RULE)} />;
    }
    return (
      <>
        {query.error ? <InlineErrorBanner message={query.error.readMessage} onRetry={() => void query.refetch()} /> : null}
        {searching && shown.length > 0 ? (
          <p className={styles.count} role="status">
            {ruleSearchCountText(shown.length, rows.length)}
          </p>
        ) : null}
        {shown.length === 0 ? (
          <EmptyState icon="Search" title={RULES.searchNoneTitle} body={ruleSearchNoneText(search)} actionLabel={RULES.searchClear} onAction={() => setSearch("")} />
        ) : reordering ? (
          <ReorderRules rows={rows} writer={writer} onAnnounce={setAnnouncement} onError={(m) => toast.show({ message: m })} />
        ) : (
          <ListCard as="ul" aria-label={RULES.list}>
            {shown.map((r) => (
              <RuleRow key={r.id} row={r} onEdit={() => edit(r.id)} onEnabled={(on) => void setEnabled(r.id, on)} />
            ))}
          </ListCard>
        )}
        {searching ? null : (
          <div className={styles.notes}>
            <p>{RULES.runAllHelp}</p>
            <p>{RULES.footer}</p>
          </div>
        )}
      </>
    );
  })();

  return (
    <>
      <PageHeader
        title={RULES.title}
        fill
        actions={
          <>
            {rows.length > 1 && !searching ? (
              <Button variant={reordering ? "primary" : "secondary"} onClick={() => setReordering((r) => !r)}>
                {reordering ? RULES.done : RULES.reorder}
              </Button>
            ) : null}
            {rows.length && !reordering ? (
              <>
                {searching ? null : (
                  <Button variant="secondary" icon="Sync" loading={running} loadingText={RULES.running} onClick={() => void runAll()}>
                    {RULES.runAll}
                  </Button>
                )}
                <Button variant="primary" icon="Plus" onClick={() => setEditor(NEW_RULE)}>
                  {RULES.add}
                </Button>
              </>
            ) : null}
          </>
        }
      />
      <div className={styles.page}>
        {showsSearch ? (
          <TextField label={RULES.searchLabel} hideLabel type="search" placeholder={RULES.searchPlaceholder} className={styles.search} value={search} onValueChange={setSearch} />
        ) : null}
        <p className={styles.intro}>{reordering ? RULES.reorderHint : RULES.intro}</p>
        {body}
        <p role="status" className="visually-hidden">
          {announcement}
        </p>
      </div>
      {editor ? (
        <RuleEditorSheet
          key={editor.ruleId ?? "new"}
          initial={editor}
          writer={writer}
          categories={activeCategories}
          allCategories={categories ?? []}
          labels={labels ?? []}
          accounts={accounts ?? []}
          onClose={() => setEditor(null)}
          onDone={(message) => {
            setEditor(null);
            toast.show({ message });
          }}
        />
      ) : null}
    </>
  );
}

/** One rule in the list (also Getting started's page 3 picture, inert). */
export function RuleRow({ row, onEdit, onEnabled }: { row: RuleRowModel; onEdit: () => void; onEnabled: (on: boolean) => void }) {
  return (
    <li className={styles.row}>
      {/* The rule's text opens the editor too (one tab stop: the Edit button). */}
      <button type="button" tabIndex={-1} className={styles.ruleText} onClick={onEdit}>
        <span className={`${styles.number} num`} aria-hidden="true">
          {row.number}
        </span>
        <span className={[styles.condition, !row.enabled && styles.off].filter(Boolean).join(" ")}>{row.condition}</span>
        <span className={styles.then}>
          <Icon name="ArrowRight" size={16} />
          <span>{row.categoryName ?? RULE_WORDS.noCategory}</span>
          {row.labels.map((l) => (
            <LabelChip key={l} name={l} />
          ))}
        </span>
      </button>
      <span className={styles.controls}>
        <Switch checked={row.enabled} onCheckedChange={onEnabled} aria-label={row.a11y} />
        <IconButton icon="Edit" label={RULES.edit(row.number)} tone="muted" onClick={onEdit} />
      </span>
    </li>
  );
}

function ReorderRules({ rows, writer, onAnnounce, onError }: { rows: readonly RuleRowModel[]; writer: RuleWriter; onAnnounce: (text: string) => void; onError: (message: string) => void }) {
  const commit = async (next: string[], id: string) => {
    onAnnounce(ruleMovedText(next.indexOf(id) + 1, next.length));
    const r = await writer.reorder(next);
    if (!r.ok) onError(r.error.message);
  };
  return (
    <ReorderList
      items={rows}
      idOf={(r) => r.id}
      aria-label={RULES.list}
      dragHint={RULES.dragHint}
      moveUpLabel={(r) => RULES.moveUp(r.condition)}
      moveDownLabel={(r) => RULES.moveDown(r.condition)}
      onMove={(next, id) => void commit(next, id)}
      content={(r) => (
        <>
          <span className={[styles.condition, !r.enabled && styles.off].filter(Boolean).join(" ")}>{r.condition}</span>
          <span className={styles.then}>
            <Icon name="ArrowRight" size={16} />
            <span>{r.categoryName ?? RULE_WORDS.noCategory}</span>
            {r.labels.map((l) => (
              <LabelChip key={l} name={l} />
            ))}
          </span>
        </>
      )}
    />
  );
}
