"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { PageHeader } from "@/shell/AppShell";
import { Button, EmptyState, Sheet } from "@/ui";
import { SplitEditor } from "./SplitEditor";
import { splitNav, transactionHref } from "./splitNav";
import { SPLIT } from "./strings";
import styles from "./Split.module.css";

/**
 * The split editor as a page (`/transaction/split/?id=`, phone; PLAN §3). Back, Save and Remove split return to the
 * transaction (the page it came from, its detail open again).
 */
export function SplitScreen() {
  const id = useSearchParams().get("id");
  const router = useRouter();
  const back = () => {
    if (splitNav.fromApp) {
      splitNav.fromApp = false;
      router.back();
    } else router.replace(transactionHref(id));
  };
  return (
    <>
      <PageHeader
        title={SPLIT.title}
        actions={
          <Button variant="text" icon="ChevronLeft" onClick={back}>
            {SPLIT.back}
          </Button>
        }
      />
      {id ? (
        <SplitEditor
          id={id}
          onDone={back}
          frame={({ body, footer }) => (
            <div className={styles.page}>
              {body}
              {footer ? <div className={styles.footer}>{footer}</div> : null}
            </div>
          )}
        />
      ) : (
        <EmptyState icon="Split" title={SPLIT.notFoundTitle} body={SPLIT.notFoundBody} actionLabel={SPLIT.toTransactions} onAction={() => router.push(transactionHref(null))} />
      )}
    </>
  );
}

/** The split editor as a dialog (640px and up; PLAN §5: forms are dialogs, same content and order as the page). */
export function SplitDialog({ id, onClose }: { id: string; onClose: () => void }) {
  return (
    <SplitEditor
      id={id}
      onDone={onClose}
      headingLevel="h3"
      frame={({ body, footer }) => (
        <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} title={SPLIT.title} footer={footer ?? undefined}>
          {body}
        </Sheet>
      )}
    />
  );
}
