"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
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
  return (
    <ToastContext.Provider value={api}>
      {children}
      <section aria-label="Notifications" className={styles.region}>
        <div role="status" className={styles.stack}>
          {current ? <ToastView key={current.id} toast={current} onDismiss={() => dismiss(current.id)} /> : null}
        </div>
      </section>
    </ToastContext.Provider>
  );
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
    <div className={styles.toast}>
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
