"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from "react";
import { IconButton } from "./IconButton";
import styles from "./Toast.module.css";

export interface ToastOptions {
  message: string;
  /** "Undo". */
  actionLabel?: string;
  onAction?: () => void;
  /** ms before it hides; paused while hovered or focused. Default 4s, 8s with an action. */
  duration?: number;
}

interface ToastItem extends ToastOptions {
  id: number;
}

interface ToastApi {
  show: (options: ToastOptions) => number;
  dismiss: (id: number) => void;
}

const ToastContext = createContext<ToastApi | null>(null);

/** Marks the toast region and each toast: the one contract overlays use to recognize a tap on a toast. */
export const TOAST_MARKER_SELECTOR = "[data-toast]";

/**
 * Whether [target] (an outside-interaction event's target) is in a toast. Overlays (Sheet, ConfirmDialog) must ignore
 * outside interaction on toasts: Undo / Dismiss are about the overlay's content, so they never close it. Radix checks
 * after the click, when Undo may have removed the toast already; `closest` still works on the detached node.
 */
export function isToastTarget(target: EventTarget | null): boolean {
  return target instanceof Element && target.closest(TOAST_MARKER_SELECTOR) !== null;
}

/** The toast API from the nearest ToastProvider. */
export function useToast(): ToastApi {
  const api = useContext(ToastContext);
  if (!api) throw new Error("useToast needs a <ToastProvider> above it");
  return api;
}

/**
 * Holds the toast queue and a live region (role="status", polite) that's always in the page, so the message is
 * announced when it appears. One toast at a time; a new one replaces the old (like Android's snackbar).
 */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [current, setCurrent] = useState<ToastItem | null>(null);
  const nextId = useRef(1);
  const dismiss = useCallback((id: number) => setCurrent((t) => (t?.id === id ? null : t)), []);
  const show = useCallback((options: ToastOptions) => {
    const id = nextId.current++;
    setCurrent({ ...options, id });
    return id;
  }, []);
  const api = useMemo(() => ({ show, dismiss }), [show, dismiss]);
  const stack = useRef<HTMLDivElement>(null);
  useToastRoom(stack, current?.id ?? null);
  return (
    <ToastContext.Provider value={api}>
      {children}
      {/* data-toast (TOAST_MARKER_SELECTOR): overlays treat a tap here (Undo, Dismiss) as inside them (isToastTarget). */}
      <section aria-label="Notifications" className={styles.region} data-toast="">
        {/* aria-live too: Radix's modal layer leaves [aria-live] regions exposed, so a toast is read over a sheet. */}
        <div ref={stack} role="status" aria-live="polite" className={styles.stack}>
          {current ? <ToastView key={current.id} toast={current} onDismiss={() => dismiss(current.id)} /> : null}
        </div>
      </section>
    </ToastContext.Provider>
  );
}

/** A toast's gap above whatever it sits on, and the room scrolled content keeps below the toast (16px). */
const TOAST_GAP = 16;

/**
 * While a toast shows: --toast-room (its height plus a gap) on the root, so `.main`, sheet bodies and scroll-padding
 * leave that much more room at the end (global.css), and the control just used (focus), if the toast landed on it, is
 * scrolled up clear of it. Cleared when the toast goes.
 */
function useToastRoom(stack: RefObject<HTMLElement | null>, id: number | null) {
  useEffect(() => {
    const root = document.documentElement;
    const toast = stack.current?.querySelector<HTMLElement>(TOAST_MARKER_SELECTOR);
    if (id === null || !toast) {
      root.style.removeProperty("--toast-room");
      return;
    }
    root.style.setProperty("--toast-room", `${Math.ceil(toast.getBoundingClientRect().height) + TOAST_GAP}px`);
    // After the room is laid out.
    const frame = requestAnimationFrame(() => uncover(toast));
    return () => cancelAnimationFrame(frame);
  }, [stack, id]);
  useEffect(
    () => () => {
      document.documentElement.style.removeProperty("--toast-room");
    },
    [],
  );
}

/** The focused control, if [toast] covers it: scroll whatever scrolls it so it ends a gap above the toast. */
function uncover(toast: HTMLElement) {
  const el = document.activeElement;
  // A control the user just used; not a heading or pane that took focus programmatically (tabIndex -1).
  if (!(el instanceof HTMLElement) || el.tabIndex < 0 || toast.contains(el)) return;
  const box = el.getBoundingClientRect();
  const cover = toast.getBoundingClientRect();
  const overlaps = box.bottom > cover.top && box.top < cover.bottom && box.right > cover.left && box.left < cover.right;
  if (!overlaps || box.height === 0 || box.height > window.innerHeight / 3) return;
  const by = Math.ceil(box.bottom - cover.top + TOAST_GAP / 2);
  scrollerOf(el).scrollBy({ top: by });
}

function scrollerOf(el: HTMLElement): Element {
  for (let n = el.parentElement; n; n = n.parentElement) {
    const y = getComputedStyle(n).overflowY;
    if ((y === "auto" || y === "scroll") && n.scrollHeight > n.clientHeight) return n;
  }
  return document.scrollingElement ?? document.documentElement;
}

/** Each mounted useToastClearance's clearance; the toast sits above the highest (a sheet over the detail pane). */
const clearances = new Map<symbol, number>();
function applyClearance() {
  const root = document.documentElement;
  const most = Math.max(0, ...clearances.values());
  if (clearances.size === 0) root.style.removeProperty("--toast-clearance");
  else root.style.setProperty("--toast-clearance", `${most}px`);
}

/**
 * Keeps toasts clear of a pinned action (a sheet or pane footer with the primary button): while [ref] is mounted and
 * on screen, the toast region sits just above its top edge instead of over it.
 */
export function useToastClearance(ref: RefObject<HTMLElement | null>, active = true) {
  useEffect(() => {
    const el = ref.current;
    if (!active || !el) return;
    const key = Symbol("clearance");
    let frame = 0;
    const measure = () => {
      frame = 0;
      const top = el.getBoundingClientRect().top;
      const clear = top > 0 && top < window.innerHeight ? window.innerHeight - top : 0;
      clearances.set(key, Math.round(clear));
      applyClearance();
    };
    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(measure);
    };
    measure();
    // Capture: the footer moves when an inner scroller (the pane, the sheet body) scrolls, not just the window.
    window.addEventListener("scroll", schedule, { passive: true, capture: true });
    window.addEventListener("resize", schedule);
    const layout = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(schedule);
    layout?.observe(document.body);
    layout?.observe(el);
    return () => {
      if (frame) cancelAnimationFrame(frame);
      window.removeEventListener("scroll", schedule, { capture: true });
      window.removeEventListener("resize", schedule);
      layout?.disconnect();
      clearances.delete(key);
      applyClearance();
    };
  }, [ref, active]);
}

function ToastView({ toast, onDismiss }: { toast: ToastItem; onDismiss: () => void }) {
  const [paused, setPaused] = useState(false);
  const duration = toast.duration ?? (toast.actionLabel ? 8000 : 4000);
  useEffect(() => {
    if (paused) return;
    const timer = window.setTimeout(onDismiss, duration);
    return () => window.clearTimeout(timer);
  }, [paused, duration, onDismiss]);
  return (
    <div
      onMouseEnter={() => setPaused(true)}
      onMouseLeave={() => setPaused(false)}
      onFocus={() => setPaused(true)}
      onBlur={() => setPaused(false)}
    >
      <Toast
        message={toast.message}
        actionLabel={toast.actionLabel}
        onAction={() => {
          toast.onAction?.();
          onDismiss();
        }}
        onDismiss={onDismiss}
      />
    </div>
  );
}

export interface ToastProps {
  message: string;
  actionLabel?: string;
  onAction?: () => void;
  onDismiss?: () => void;
}

/** Twin of QsSnackbarContent: inverse surface, the message, an accent-soft action and a dismiss button. */
export function Toast({ message, actionLabel, onAction, onDismiss }: ToastProps) {
  return (
    // data-toast on the toast itself too: still there on the detached node after Undo removes it (isToastTarget).
    <div className={styles.toast} data-toast="">
      <p className={styles.message}>{message}</p>
      {actionLabel ? (
        <button type="button" className={`${styles.action} hit`} onClick={onAction}>
          {actionLabel}
        </button>
      ) : null}
      {onDismiss ? <IconButton icon="Close" label="Dismiss" className={styles.dismiss} onClick={onDismiss} /> : null}
    </div>
  );
}
