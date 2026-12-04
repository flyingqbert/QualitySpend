"use client";

import { useEffect, useState } from "react";

/**
 * An element's width and the root font size in px (a 1rem probe, so 150% text re-lays out the drawing even when the
 * width doesn't change). [fallbackWidth] before the first measure (and in tests, where nothing has a size).
 */
export function useSize(fallbackWidth: number) {
  const [el, setEl] = useState<HTMLElement | null>(null);
  const [probe, setProbe] = useState<HTMLElement | null>(null);
  const [size, setSize] = useState({ width: fallbackWidth, rem: 16 });
  useEffect(() => {
    if (!el) return;
    const read = () => {
      const width = el.clientWidth || fallbackWidth;
      const rem = probe?.getBoundingClientRect().width || 16;
      setSize((s) => (s.width === width && s.rem === rem ? s : { width, rem }));
    };
    read();
    if (typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(read);
    ro.observe(el);
    if (probe) ro.observe(probe);
    return () => ro.disconnect();
  }, [el, probe, fallbackWidth]);
  return { ref: setEl, probeRef: setProbe, width: size.width, rem: size.rem, large: size.rem >= 20 };
}
