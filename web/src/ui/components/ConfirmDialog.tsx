"use client";

import * as Dialog from "@radix-ui/react-dialog";
import { useId, type ReactNode } from "react";
import { Button } from "./Button";
import { useReturnFocus } from "./returnFocus";
import { isToastTarget } from "./Toast";
import styles from "./ConfirmDialog.module.css";

export interface ConfirmDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  body: string;
  /** Screen readers: [body] as said, when it shows a masked amount (Hide balances: "… drops to hidden a month …"). */
  bodySpoken?: string;
  /** A second paragraph under the body ("You can sign in again later…"). */
  note?: string;
  confirmLabel: string;
  onConfirm: () => void;
  dismissLabel?: string;
  /** The action can't be undone: danger fill on the confirm button (the only place danger appears). */
  destructive?: boolean;
  /** Confirm in progress ("Deleting…"). */
  loading?: boolean;
  loadingText?: string;
  /** Catalog / tests only: draw it in place, without a modal layer. */
  inline?: boolean;
}

/**
 * Twin of QsConfirmDialog, for consequential actions only (routine edits are optimistic + Undo). An alertdialog:
 * focus starts on Cancel, Esc cancels, focus returns to the opener.
 */
export function ConfirmDialog({
  open,
  onOpenChange,
  title,
  body: bodyText,
  bodySpoken,
  note,
  confirmLabel,
  onConfirm,
  dismissLabel = "Cancel",
  destructive = false,
  loading,
  loadingText,
  inline = false,
}: ConfirmDialogProps) {
  const inlineId = useId();
  const body = bodySpoken ? (
    <>
      <span aria-hidden="true">{bodyText}</span>
      <span className="visually-hidden">{bodySpoken}</span>
    </>
  ) : (
    bodyText
  );
  const returnFocus = useReturnFocus(open && !inline);
  const actions = (cancel: ReactNode) => (
    <div className={styles.actions}>
      {cancel}
      <Button variant={destructive ? "destructive" : "primary"} onClick={onConfirm} loading={loading} loadingText={loadingText}>
        {confirmLabel}
      </Button>
    </div>
  );
  if (inline) {
    return (
      <section role="group" aria-labelledby={`${inlineId}-t`} aria-describedby={`${inlineId}-b`} className={`${styles.card} ${styles.inline}`}>
        <h2 id={`${inlineId}-t`} className={styles.title}>{title}</h2>
        <div id={`${inlineId}-b`} className={styles.text}>
          <p className={styles.body}>{body}</p>
          {note ? <p className={styles.body}>{note}</p> : null}
        </div>
        {actions(<Button onClick={() => onOpenChange(false)}>{dismissLabel}</Button>)}
      </section>
    );
  }
  return (
    <Dialog.Root open={open} onOpenChange={onOpenChange}>
      <Dialog.Portal>
        <Dialog.Overlay className={styles.overlay} />
        <Dialog.Content
          role="alertdialog"
          onCloseAutoFocus={returnFocus}
          // A toast's Undo / Dismiss isn't a tap outside this dialog (isToastTarget).
          onInteractOutside={(e) => {
            if (isToastTarget(e.target)) e.preventDefault();
          }}
          className={`${styles.card} ${styles.modal}`}
        >
          <Dialog.Title className={styles.title}>{title}</Dialog.Title>
          {note ? (
            <Dialog.Description asChild>
              <div className={styles.text}>
                <p className={styles.body}>{body}</p>
                <p className={styles.body}>{note}</p>
              </div>
            </Dialog.Description>
          ) : (
            <Dialog.Description className={styles.body}>{body}</Dialog.Description>
          )}
          {actions(
            <Dialog.Close asChild>
              <Button>{dismissLabel}</Button>
            </Dialog.Close>,
          )}
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
