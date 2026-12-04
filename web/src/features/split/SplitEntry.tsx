"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Txn } from "@/data/txnFilter";
import { formatMoney, splitCaption, UNCATEGORIZED_NAME } from "@/display";
import { ListCard, NavigationRow, useMediaQuery } from "@/ui";
import { SplitDialog } from "./SplitScreen";
import { splitNav } from "./splitNav";
import { SPLIT } from "./strings";
import styles from "./Split.module.css";

/** Where the split editor opens: a dialog from 640px, its own page on a phone (PLAN §3). */
function useOpenSplit(id: string) {
  const router = useRouter();
  const dialog = useMediaQuery("(min-width: 640px)");
  const [open, setOpen] = useState(false);
  const openSplit = () => {
    if (dialog) return setOpen(true);
    splitNav.fromApp = true;
    router.push(`/transaction/split/?id=${encodeURIComponent(id)}`);
  };
  return { openSplit, dialog: open ? <SplitDialog id={id} onClose={() => setOpen(false)} /> : null };
}

/** The detail's "Split transaction" row (Android: "Divide $64.19 across categories"), for a row that isn't split. */
export function SplitEntryRow({ t }: { t: Txn }) {
  const { openSplit, dialog } = useOpenSplit(t.id);
  return (
    <>
      <ListCard>
        <NavigationRow title={SPLIT.detailSplit} subtitle={splitCaption(t.amountCents)} icon="Split" onClick={openSplit} />
      </ListCard>
      {dialog}
    </>
  );
}

/** A split row's lines ("Household $38.20") and Edit split. */
export function SplitSummary({ t, nameOf, headingId }: { t: Txn; nameOf: (id: string) => string | undefined; headingId: string }) {
  const { openSplit, dialog } = useOpenSplit(t.id);
  return (
    <>
      <ListCard>
        <ul aria-labelledby={headingId} className={styles.summaryList}>
          {t.splits.map((s) => (
            <li key={s.categoryId} className={styles.summaryLine}>
              <span>{nameOf(s.categoryId) ?? UNCATEGORIZED_NAME}</span>
              <span className="num">{formatMoney(s.amountCents)}</span>
            </li>
          ))}
        </ul>
        <NavigationRow title={SPLIT.detailEdit} icon="Split" onClick={openSplit} />
      </ListCard>
      {dialog}
    </>
  );
}
