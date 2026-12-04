"use client";

import * as Dialog from "@radix-ui/react-dialog";
import { useId, type ReactNode } from "react";
import { IconButton } from "./IconButton";
import { useReturnFocus } from "./returnFocus";
import styles from "./Sheet.module.css";

export interface SheetProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  subtitle?: string;
  /** Pinned under the body behind a hairline (a primary "Save"). */
  footer?: ReactNode;
  children: ReactNode;
  /**
   * How it presents from 640px up: a centered `dialog` (pickers, short forms), a right-side `panel` (detail, goal
   * editing) or a `command` dialog pinned near the top, so it doesn't move as its results change (the command
   * palette). Below 640px all are a bottom sheet, like Android.
   */
  variant?: "dialog" | "panel" | "command";
  /**
   * Runs as it closes, before focus goes back to the opener; call `event.preventDefault()` to put focus somewhere
   * else (the command palette sends it to the page it opened).
   */
  onCloseAutoFocus?: (event: Event) => void;
  /**
   * The body is long reading with nothing to focus in it (the shortcut help): it becomes a tab stop, so it scrolls
   * from the keyboard (WCAG 2.1.1; axe `scrollable-region-focusable`).
   */
  scrollFocusable?: boolean;
  /** Catalog / tests only: draw the sheet in place, without a modal layer. */
  inline?: boolean;
}

/**
 * Twin of QsBottomSheet, one API for all breakpoints (PLAN §5). Radix Dialog: traps focus, closes on Esc or a scrim
 * click, returns focus to the opener.
 */
export function Sheet({ open, onOpenChange, title, subtitle, footer, children, variant = "dialog", inline = false, onCloseAutoFocus, scrollFocusable = false }: SheetProps) {
  const inlineId = useId();
  const returnFocus = useReturnFocus(open && !inline);
  const closeAutoFocus = (event: Event) => {
    onCloseAutoFocus?.(event);
    if (!event.defaultPrevented) returnFocus(event);
  };
  if (inline) {
    return (
      <section aria-labelledby={`${inlineId}-t`} className={`${styles.content} ${styles.inline} ${styles[variant]}`}>
        <SheetHeader
          title={<h2 id={`${inlineId}-t`} className={styles.title}>{title}</h2>}
          subtitle={subtitle ? <p className={styles.subtitle}>{subtitle}</p> : null}
          close={<IconButton icon="Close" label="Close" tone="muted" onClick={() => onOpenChange(false)} />}
        />
        <div className={styles.body}>{children}</div>
        {footer ? <div className={styles.footer}>{footer}</div> : null}
      </section>
    );
  }
  return (
    <Dialog.Root open={open} onOpenChange={onOpenChange}>
      <Dialog.Portal>
        <Dialog.Overlay className={styles.overlay} />
        <Dialog.Content className={`${styles.content} ${styles.modal} ${styles[variant]}`} onCloseAutoFocus={closeAutoFocus} {...(subtitle ? {} : { "aria-describedby": undefined })}>
          <SheetHeader
            title={<Dialog.Title className={styles.title}>{title}</Dialog.Title>}
            subtitle={subtitle ? <Dialog.Description className={styles.subtitle}>{subtitle}</Dialog.Description> : null}
            close={
              <Dialog.Close asChild>
                <IconButton icon="Close" label="Close" tone="muted" />
              </Dialog.Close>
            }
          />
          <div className={styles.body} {...(scrollFocusable ? { tabIndex: 0, role: "region", "aria-label": title } : {})}>
            {children}
          </div>
          {footer ? <div className={styles.footer}>{footer}</div> : null}
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

function SheetHeader({ title, subtitle, close }: { title: ReactNode; subtitle: ReactNode; close: ReactNode }) {
  return (
    <div className={styles.header}>
      <span className={styles.handle} aria-hidden="true" />
      <div className={styles.heading}>
        {title}
        {subtitle}
      </div>
      {close}
    </div>
  );
}
