"use client";

import { useEffect, type RefObject } from "react";

/**
 * Marks the scroller [ref] with `data-scroll-more` while there's more below its bottom edge, which draws the short
 * fade from global.css (`[data-scroll-cue]`; give the scroller that attribute too). Re-checked on scroll, on a resize
 * of the scroller or its children, and when its children change.
 */
export function useScrollCue(ref: RefObject<HTMLElement | null>, active = true) {
  useEffect(() => {
    const el = ref.current;
    if (!active || !el) return;
    let frame = 0;
    const check = () => {
      frame = 0;
      const more = el.scrollHeight - el.scrollTop - el.clientHeight > 1;
      el.toggleAttribute("data-scroll-more", more);
    };
    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(check);
    };
    // A field focused (Tab, a tap) where the fade or a pinned footer covers it: scroll it clear, above both.
    const reveal = (e: FocusEvent) => {
      const field = e.target;
      if (!(field instanceof HTMLElement) || field === el) return;
      const box = field.getBoundingClientRect();
      const footer = el.querySelector<HTMLElement>("[data-pinned-footer]");
      const bottom = Math.min(el.getBoundingClientRect().bottom, footer && !footer.contains(field) ? footer.getBoundingClientRect().top : Infinity);
      const clear = bottom - cueHeight();
      if (box.bottom > clear && box.height < el.clientHeight / 2) el.scrollBy({ top: Math.ceil(box.bottom - clear) });
    };
    check();
    el.addEventListener("scroll", schedule, { passive: true });
    el.addEventListener("focusin", reveal);
    const sizes = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(schedule);
    const watchChildren = () => {
      sizes?.disconnect();
      sizes?.observe(el);
      for (const child of el.children) sizes?.observe(child);
    };
    watchChildren();
    const tree = typeof MutationObserver === "undefined" ? null : new MutationObserver(() => {
      watchChildren();
      schedule();
    });
    tree?.observe(el, { childList: true, subtree: true });
    return () => {
      if (frame) cancelAnimationFrame(frame);
      el.removeEventListener("scroll", schedule);
      el.removeEventListener("focusin", reveal);
      sizes?.disconnect();
      tree?.disconnect();
      el.removeAttribute("data-scroll-more");
    };
  }, [ref, active]);
}

/** The fade's height (`--scroll-cue-h`: 1rem, global.css) in px, so it grows with the text size. */
function cueHeight(): number {
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize);
  return Number.isFinite(rem) && rem > 0 ? rem : 16;
}
