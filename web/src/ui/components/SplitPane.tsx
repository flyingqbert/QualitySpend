"use client";

import { useEffect, useRef, type ReactNode } from "react";
import { useScrollCue } from "./useScrollCue";
import styles from "./SplitPane.module.css";

export interface SplitPaneProps {
  list: ReactNode;
  /** The detail; null = the list alone. Render it in an `aside` with an accessible name. */
  detail: ReactNode | null;
}

/**
 * Web-only list + detail split (PLAN §2, ≥ 1200px): a 440px list that keeps its own scroll and selection, the detail
 * beside it (≥ 520px). Callers switch to a Sheet below 1200px.
 *
 * The detail is sticky and scrolls on its own. Its height is capped to the viewport space below its current top (it
 * starts under the page header, then sticks at the top), so its bottom edge, and a footer pinned there, is always on
 * screen.
 */
export function SplitPane({ list, detail }: SplitPaneProps) {
  const pane = useRef<HTMLDivElement>(null);
  const open = detail != null;
  useScrollCue(pane, open);

  useEffect(() => {
    const el = pane.current;
    if (!open || !el) return;
    let frame = 0;
    const fit = () => {
      frame = 0;
      const top = Math.max(el.getBoundingClientRect().top, 0);
      el.style.setProperty("--pane-top", `${Math.round(top)}px`);
    };
    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(fit);
    };
    fit();
    window.addEventListener("scroll", schedule, { passive: true });
    window.addEventListener("resize", schedule);
    // Text size or content above the pane changing moves its top without a scroll or resize event.
    const layout = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(schedule);
    layout?.observe(document.body);
    return () => {
      layout?.disconnect();
      if (frame) cancelAnimationFrame(frame);
      window.removeEventListener("scroll", schedule);
      window.removeEventListener("resize", schedule);
    };
  }, [open]);

  return (
    <div className={open ? styles.split : undefined}>
      <div className={open ? styles.list : undefined}>{list}</div>
      {open ? (
        <div ref={pane} className={styles.detail} data-scroll-cue="">
          {detail}
        </div>
      ) : null}
    </div>
  );
}
