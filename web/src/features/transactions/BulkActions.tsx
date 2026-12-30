"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import type { ApiResult } from "@/api/client";
import { txKeys, useTxnWriter, type BulkChange, type BulkResult, type Category, type Label } from "@/data/transactions";
import type { Txn, TxnFilter } from "@/data/txnFilter";
import {
  BULK,
  bulkAllMatchingSelected,
  bulkCategorySubtitle,
  bulkCategorySubtitleAllMatching,
  bulkExcluded,
  bulkIncluded,
  bulkMarkedReviewed,
  bulkMovedToNeedsReview,
  bulkResultMessage,
  bulkSelectAllMatching,
  bulkSelectedDetail,
  bulkSelectedCount,
  bulkSelectShown,
  bulkTooManyMatching,
  bulkUndone,
} from "@/display";
import { BulkBar, BulkBarButton, Kbd, ListCard, NavigationRow, OptionGroup, OptionRow, Sheet, useToast } from "@/ui";
import { useShortcuts } from "@/ui/shortcuts";
import { allShownSelected, selectAllMatching, selectedCount, selectedShown, toggleShown, type Selection } from "./selection";
import styles from "./TransactionsScreen.module.css";

export interface BulkActionsProps {
  selection: Selection;
  onSelectionChange: (s: Selection) => void;
  /** The loaded rows' ids as shown. */
  order: readonly string[];
  rows: readonly Txn[];
  filter: TxnFilter;
  /** The server's count of rows the filters match (null until the summary loads). */
  matching: number | null;
  categories: readonly Category[];
  labels: readonly Label[];
  /** Key hints (B, Esc) on wide screens. */
  showKeys: boolean;
  /** Bumped by the B key: opens Set category. */
  categoryRequest: number;
  /** The bar closed (Clear, Esc, or an action started): the screen puts focus back on the list. */
  onDone: () => void;
}

type Menu = "category" | "labels" | "more" | null;

/**
 * The bulk bar (wireframe 3): replaces the filter row while rows are selected. Each action is one
 * `POST /v1/transactions/bulk` (on the selected ids, or the filter for "Select all N matching" with the count shown),
 * patched into every cached list at once and rolled back on failure; one toast says what changed, with Undo
 * (`POST /v1/transactions/restore` with the response's previous state).
 */
export function BulkActions({ selection, onSelectionChange, order, rows, filter, matching, categories, labels, showKeys, categoryRequest, onDone }: BulkActionsProps) {
  // B is a single-key shortcut: its hint goes when Keyboard shortcuts are off (Esc stays).
  const [shortcuts] = useShortcuts();
  const writer = useTxnWriter();
  const toast = useToast();
  const qc = useQueryClient();
  const [menu, setMenu] = useState<Menu>(null);

  useEffect(() => {
    if (categoryRequest > 0) setMenu("category");
  }, [categoryRequest]);

  const shownIds = selectedShown(selection, order);
  const count = selectedCount(selection, order, matching);
  const allShown = allShownSelected(selection, order);
  const byId = new Map(rows.map((t) => [t.id, t]));
  const selectedRows = shownIds.flatMap((id) => byId.get(id) ?? []);
  const amounts = selection.all ? null : bulkSelectedDetail(selectedRows.map((t) => t.amountCents));
  const label = selection.all ? bulkAllMatchingSelected(count) : bulkSelectedCount(count);
  const more = matching !== null && matching > order.length;

  // Labels the selected rows carry (all of them for "all matching": the unloaded ones may carry any).
  const onRows = new Set(selectedRows.flatMap((t) => t.labelIds));
  const removable = selection.all ? labels : labels.filter((l) => onRows.has(l.id));

  const categorySubtitle = selection.all
    ? bulkCategorySubtitleAllMatching(count)
    : bulkCategorySubtitle(count, selectedRows.filter((t) => t.needsReview && !t.splits.length).length, selectedRows.filter((t) => t.splits.length).length);

  const run = async (change: BulkChange, said: (r: BulkResult) => { text: string; canUndo: boolean }) => {
    setMenu(null);
    const before = selection;
    const target = selection.all && matching !== null ? { filter, expectedCount: matching } : { ids: shownIds };
    onSelectionChange({ ids: new Set(), anchor: null, all: false });
    onDone();
    const r: ApiResult<BulkResult> = await writer.bulk(target, change);
    if (!r.ok) {
      toast.show({ message: r.error.message });
      // Back as it was, so it can be tried again; "all matching" falls back to the loaded rows (the count may be stale).
      onSelectionChange({ ...before, all: false });
      void qc.invalidateQueries({ queryKey: txKeys.summaries });
      return;
    }
    const result = said(r.value);
    if (!result.canUndo) {
      toast.show({ message: result.text });
      return;
    }
    const previous = r.value.previous;
    toast.show({
      message: result.text,
      actionLabel: "Undo",
      onAction: () =>
        void writer.restoreMany(previous).then((u) => {
          toast.show({ message: u.ok ? bulkUndone(u.value.restored, u.value.skipped) : u.error.message });
        }),
    });
  };

  /** For the web-only actions (reviewed, budgets). */
  const counted = (text: (n: number) => string) => (r: BulkResult) =>
    r.updated > 0 ? { text: text(r.updated), canUndo: true } : { text: BULK.nothingChanged, canUndo: false };
  const nameOf = (list: readonly { id: string; name: string }[], id: string) => list.find((x) => x.id === id)?.name ?? "";

  const extra = selection.all ? null : !allShown ? (
    <BulkBarButton link onClick={() => onSelectionChange(toggleShown(selection, order))}>
      {bulkSelectShown(order.length)}
    </BulkBarButton>
  ) : more && matching !== null ? (
    matching <= BULK.max ? (
      <BulkBarButton link onClick={() => onSelectionChange(selectAllMatching(selection, order))}>
        {bulkSelectAllMatching(matching)}
      </BulkBarButton>
    ) : (
      <span className={styles.barNote}>{bulkTooManyMatching(matching)}</span>
    )
  ) : null;

  const clear = () => {
    onSelectionChange({ ids: new Set(), anchor: selection.anchor, all: false });
    onDone();
  };

  return (
    <>
      <BulkBar count={label} detail={showKeys ? amounts : null} extra={extra} onEscape={clear}>
        <BulkBarButton onClick={() => setMenu("category")} shortcut={showKeys && shortcuts ? <Kbd>B</Kbd> : undefined}>
          {BULK.setCategory}
        </BulkBarButton>
        <BulkBarButton icon="Tag" onClick={() => setMenu("labels")}>
          {BULK.labels}
        </BulkBarButton>
        <BulkBarButton icon="Check" onClick={() => void run({ kind: "reviewed", reviewed: true }, counted(bulkMarkedReviewed))}>
          {BULK.markReviewed}
        </BulkBarButton>
        <BulkBarButton onClick={() => setMenu("more")}>{BULK.more}</BulkBarButton>
        <BulkBarButton quiet onClick={clear} shortcut={showKeys ? <Kbd>Esc</Kbd> : undefined}>
          {BULK.clear}
        </BulkBarButton>
      </BulkBar>

      <Sheet open={menu === "category"} onOpenChange={(o) => setMenu(o ? "category" : null)} title={BULK.setCategory} subtitle={categorySubtitle}>
        <OptionGroup label={BULK.setCategory}>
          {categories.map((c) => (
            <OptionRow key={c.id} title={c.name} selected={false} onSelect={() => void run({ kind: "category", categoryId: c.id }, (r) => bulkResultMessage("category", c.name, r))} />
          ))}
        </OptionGroup>
      </Sheet>

      <Sheet open={menu === "labels"} onOpenChange={(o) => setMenu(o ? "labels" : null)} title={BULK.labels} subtitle={label}>
        <div className={styles.sheetStack}>
          <h3 className={styles.sheetHeading}>{BULK.addLabel}</h3>
          <ListCard>
            {labels.map((l) => (
              <NavigationRow
                key={l.id}
                title={l.name}
                icon="Tag"
                showChevron={false}
                onClick={() => void run({ kind: "addLabel", labelId: l.id }, (r) => bulkResultMessage("addLabel", nameOf(labels, l.id), r))}
              />
            ))}
          </ListCard>
          {removable.length ? (
            <>
              <h3 className={styles.sheetHeading}>{BULK.removeLabel}</h3>
              <ListCard>
                {removable.map((l) => (
                  <NavigationRow
                    key={l.id}
                    title={l.name}
                    icon="Close"
                    showChevron={false}
                    onClick={() => void run({ kind: "removeLabel", labelId: l.id }, (r) => bulkResultMessage("removeLabel", nameOf(labels, l.id), r))}
                  />
                ))}
              </ListCard>
            </>
          ) : null}
        </div>
      </Sheet>

      <Sheet open={menu === "more"} onOpenChange={(o) => setMenu(o ? "more" : null)} title={BULK.more} subtitle={label}>
        <ListCard>
          <NavigationRow title={BULK.needsReview} showChevron={false} onClick={() => void run({ kind: "reviewed", reviewed: false }, counted(bulkMovedToNeedsReview))} />
          <NavigationRow title={BULK.exclude} showChevron={false} onClick={() => void run({ kind: "excluded", excluded: true }, counted(bulkExcluded))} />
          <NavigationRow title={BULK.include} showChevron={false} onClick={() => void run({ kind: "excluded", excluded: false }, counted(bulkIncluded))} />
        </ListCard>
      </Sheet>
    </>
  );
}
