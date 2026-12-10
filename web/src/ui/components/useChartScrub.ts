"use client";

import { useState, type KeyboardEvent, type PointerEvent } from "react";

/**
 * A chart as a slider over its [count] points: dragging, hovering, or ← / → (Page Up/Down, Home / End) while focused
 * reports an index; Escape, blur or letting go clears it (null). [at] is the index shown now; [indexAt] finds the one
 * under a pointer. Spread the result on the element with `role="slider"`.
 */
export function useChartScrub({ count, at, onScrub, indexAt }: {
  count: number;
  at: number | null;
  onScrub: (index: number | null) => void;
  indexAt: (clientX: number, box: DOMRect) => number;
}) {
  const [pressed, setPressed] = useState(false);
  const onPointer = (e: PointerEvent<HTMLElement>, down = false) => {
    if (down) {
      setPressed(true);
      e.currentTarget.setPointerCapture?.(e.pointerId);
    }
    if (down || pressed || e.pointerType === "mouse") onScrub(indexAt(e.clientX, e.currentTarget.getBoundingClientRect()));
  };
  const onKeyDown = (e: KeyboardEvent<HTMLElement>) => {
    const last = count - 1;
    const now = at ?? -1;
    const next =
      e.key === "ArrowRight" || e.key === "ArrowUp"
        ? Math.min(last, now + 1)
        : e.key === "ArrowLeft" || e.key === "ArrowDown"
          ? Math.max(0, now < 0 ? 0 : now - 1)
          : e.key === "PageUp"
            ? Math.min(last, Math.max(0, now) + 5)
            : e.key === "PageDown"
              ? Math.max(0, now - 5)
              : e.key === "Home"
                ? 0
                : e.key === "End"
                  ? last
                  : e.key === "Escape"
                    ? null
                    : undefined;
    if (next === undefined) return;
    e.preventDefault();
    onScrub(next);
  };
  return {
    onKeyDown,
    onBlur: () => onScrub(null),
    onPointerDown: (e: PointerEvent<HTMLElement>) => onPointer(e, true),
    onPointerMove: (e: PointerEvent<HTMLElement>) => onPointer(e),
    onPointerUp: (e: PointerEvent<HTMLElement>) => {
      setPressed(false);
      if (e.pointerType !== "mouse") onScrub(null);
    },
    onPointerLeave: () => {
      if (!pressed) onScrub(null);
    },
    onPointerCancel: () => {
      setPressed(false);
      onScrub(null);
    },
  };
}
