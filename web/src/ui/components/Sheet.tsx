"use client";

import * as Dialog from "@radix-ui/react-dialog";
import { useId, useMemo, useState, type ReactNode } from "react";
import { IconButton } from "./IconButton";
import { useReturnFocus } from "./returnFocus";
import { isToastTarget, useToastClearance } from "./Toast";
import { useScrollCue } from "./useScrollCue";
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
  /** Opens with focus on its title instead of its first control: a sheet that opened by itself after an action, to be read first. */
  focusTitle?: boolean;
  /** Catalog / tests only: draw the sheet in place, without a modal layer. */
  inline?: boolean;
  /**
   * A text button in the header's trailing slot instead of × (a walkthrough's "Skip"; QsBottomSheet `headerAction`).
   * Esc and a click outside still close it.
   */
  headerAction?: ReactNode;
  /** The ×'s spoken label (default "Close"): "Close getting started". */
  closeLabel?: string;
}

/**
 * Twin of QsBottomSheet, one API for all breakpoints (PLAN §5). Radix Dialog: traps focus, closes on Esc or a scrim
 * click, returns focus to the opener.
 */
export function Sheet({
  open,
  onOpenChange,
  title,
  subtitle,
  footer,
  children,
  variant = "dialog",
  inline = false,
  onCloseAutoFocus,
  scrollFocusable = false,
  focusTitle = false,
  headerAction,
  closeLabel = "Close",
}: SheetProps) {
  const inlineId = useId();
  const returnFocus = useReturnFocus(open && !inline);
  // Callback refs: Radix's portal mounts the content a render after the Sheet, so plain refs are still empty in its
  // effects. More below the fold gets a fade at the body's edge; a toast sits above the pinned footer, not over Save.
  const [bodyEl, setBodyEl] = useState<HTMLDivElement | null>(null);
  const [footEl, setFootEl] = useState<HTMLDivElement | null>(null);
  const body = useMemo(() => ({ current: bodyEl }), [bodyEl]);
  const foot = useMemo(() => ({ current: footEl }), [footEl]);
  useScrollCue(body, open && !inline);
  useToastClearance(foot, open && !inline && !!footer);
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
          close={headerAction ? <span className={styles.action}>{headerAction}</span> : <IconButton icon="Close" label={closeLabel} tone="muted" onClick={() => onOpenChange(false)} />}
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
        <Dialog.Content
          className={`${styles.content} ${styles.modal} ${styles[variant]}`}
          data-sheet-modal=""
          onCloseAutoFocus={closeAutoFocus}
          onOpenAutoFocus={(e) => {
            if (!focusTitle) return;
            e.preventDefault();
            (e.currentTarget as HTMLElement).querySelector<HTMLElement>("[data-sheet-title]")?.focus();
          }}
          // A toast's Undo or Dismiss is about this sheet's content: tapping it isn't a tap outside, so the sheet stays.
          onInteractOutside={(e) => {
            if (isToastTarget(e.target)) e.preventDefault();
          }}
          {...(subtitle ? {} : { "aria-describedby": undefined })}
        >
          <SheetHeader
            title={
              <Dialog.Title className={styles.title} data-sheet-title="" tabIndex={focusTitle ? -1 : undefined}>
                {title}
              </Dialog.Title>
            }
            subtitle={subtitle ? <Dialog.Description className={styles.subtitle}>{subtitle}</Dialog.Description> : null}
            close={
              headerAction ? (
                <span className={styles.action}>{headerAction}</span>
              ) : (
                <Dialog.Close asChild>
                  <IconButton icon="Close" label={closeLabel} tone="muted" />
                </Dialog.Close>
              )
            }
          />
          <div ref={setBodyEl} className={styles.body} data-scroll-cue="" {...(scrollFocusable ? { tabIndex: 0, role: "region", "aria-label": title } : {})}>
            {children}
          </div>
          {footer ? (
            <div ref={setFootEl} className={styles.footer}>
              {footer}
            </div>
          ) : null}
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
