"use client";

import { useEffect, useRef } from "react";
import { useTransaction } from "@/data/transactions";
import { Sheet, Spinner } from "@/ui";
import { TransactionDetail } from "./TransactionDetail";
import styles from "./TransactionsScreen.module.css";

/** What Transactions and a category's month (budgets/CategoryMonthScreen) both put around their list. */

/** Below 1200px the detail is a sheet: a right drawer from 640px, a bottom sheet on phones. */
export function DetailSheet({ id, usage, onClose }: { id: string; usage: ReadonlyMap<string, number>; onClose: () => void }) {
  const t = useTransaction(id).data;
  return (
    <Sheet open onOpenChange={(o) => !o && onClose()} title={t?.merchant ?? "Transaction"} variant="panel">
      <TransactionDetail id={id} usage={usage} onClose={onClose} inSheet />
    </Sheet>
  );
}

/** Infinite scroll: loads the next page when the end of the list comes into view. */
export function LoadMore({ hasMore, loading, onMore }: { hasMore: boolean; loading: boolean; onMore: () => void }) {
  const sentinel = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = sentinel.current;
    if (!el || !hasMore || typeof IntersectionObserver === "undefined") return;
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) onMore();
    }, { rootMargin: "400px 0px" });
    io.observe(el);
    return () => io.disconnect();
  }, [hasMore, onMore]);
  if (!hasMore) return null;
  return (
    <div ref={sentinel} className={styles.loadMore} role="status">
      {loading ? (
        <>
          <Spinner /> Loading more
        </>
      ) : null}
    </div>
  );
}
