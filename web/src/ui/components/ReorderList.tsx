"use client";

import { useLayoutEffect, useRef, useState, type PointerEvent as ReactPointerEvent, type ReactNode } from "react";
import { ListCard } from "./Card";
import { IconButton } from "./IconButton";
import styles from "./ReorderList.module.css";

/** [ids] with [id] moved [delta] places (unchanged at the ends). */
export function moved(ids: readonly string[], id: string, delta: number): string[] {
  const from = ids.indexOf(id);
  const to = from + delta;
  if (from < 0 || to < 0 || to >= ids.length) return [...ids];
  const out = [...ids];
  out.splice(to, 0, ...out.splice(from, 1));
  return out;
}

/** Where a dragged row lands: before the first other row whose middle is below the pointer. */
export function dropIndex(middles: readonly number[], y: number): number {
  const i = middles.findIndex((m) => y < m);
  return i < 0 ? middles.length : i;
}

export interface ReorderListProps<T> {
  items: readonly T[];
  idOf: (item: T) => string;
  /** The list's accessible name (the id of its heading). */
  labelledBy?: string;
  "aria-label"?: string;
  /** The row's text (it is also the drag handle). */
  content: (item: T) => ReactNode;
  moveUpLabel: (item: T) => string;
  moveDownLabel: (item: T) => string;
  /** The handle's tooltip ("Drag to reorder"). */
  dragHint: string;
  /** A move by key or drag: the new order and the row that moved. */
  onMove: (ids: string[], id: string) => void;
}

/**
 * The reorder mode of a list (Manage categories, Rules; Android's Reorder with Move up / Move down): each row has Move
 * up / Move down buttons, and its text can be dragged. After a keyboard move focus follows the row (to its other arrow
 * once it reaches an end). The order on screen while dragging is sent when the row is let go.
 */
export function ReorderList<T>({ items, idOf, labelledBy, "aria-label": ariaLabel, content, moveUpLabel, moveDownLabel, dragHint, onMove }: ReorderListProps<T>) {
  const ids = items.map(idOf);
  const byId = new Map(items.map((c) => [idOf(c), c]));
  const [dragOrder, setDragOrder] = useState<string[] | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const drag = useRef<{ id: string; start: string[]; pointerId: number } | null>(null);
  const list = useRef<HTMLDivElement>(null);
  const refocus = useRef<{ id: string; dir: "up" | "down" } | null>(null);
  const order = dragOrder ?? ids;

  useLayoutEffect(() => {
    const f = refocus.current;
    if (!f) return;
    refocus.current = null;
    const button = (dir: "up" | "down") => list.current?.querySelector<HTMLButtonElement>(`[data-move="${CSS.escape(f.id)}:${dir}"]`);
    const same = button(f.dir);
    (same && !same.disabled ? same : button(f.dir === "up" ? "down" : "up"))?.focus();
  });

  const move = (id: string, delta: number) => {
    const next = moved(ids, id, delta);
    if (next.join() === ids.join()) return;
    refocus.current = { id, dir: delta < 0 ? "up" : "down" };
    onMove(next, id);
  };

  const onPointerDown = (e: ReactPointerEvent<HTMLElement>, id: string) => {
    if (e.button !== 0 || drag.current) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    drag.current = { id, start: ids, pointerId: e.pointerId };
    setDragOrder(ids);
    setDragging(id);
  };
  const onPointerMove = (e: ReactPointerEvent<HTMLElement>) => {
    const d = drag.current;
    if (!d || e.pointerId !== d.pointerId || !list.current) return;
    const rows = [...list.current.querySelectorAll<HTMLElement>("[data-reorder-id]")].filter((r) => r.dataset.reorderId !== d.id);
    const middles = rows.map((r) => {
      const box = r.getBoundingClientRect();
      return box.top + box.height / 2;
    });
    const at = dropIndex(middles, e.clientY);
    const others = rows.map((r) => r.dataset.reorderId!);
    const next = [...others.slice(0, at), d.id, ...others.slice(at)];
    setDragOrder((cur) => (cur && cur.join() === next.join() ? cur : next));
  };
  const onPointerEnd = (e: ReactPointerEvent<HTMLElement>, cancelled: boolean) => {
    const d = drag.current;
    if (!d || e.pointerId !== d.pointerId) return;
    drag.current = null;
    const next = dragOrder ?? d.start;
    setDragOrder(null);
    setDragging(null);
    if (!cancelled && next.join() !== d.start.join()) onMove(next, d.id);
  };

  return (
    <div ref={list}>
      <ListCard as="ul" aria-labelledby={labelledBy} aria-label={ariaLabel}>
        {order.map((id, i) => {
          const item = byId.get(id);
          if (item === undefined) return null;
          return (
            <li key={id} data-reorder-id={id} className={[styles.row, dragging === id && styles.dragging].filter(Boolean).join(" ")}>
              <span
                className={styles.grab}
                title={dragHint}
                onPointerDown={(e) => onPointerDown(e, id)}
                onPointerMove={onPointerMove}
                onPointerUp={(e) => onPointerEnd(e, false)}
                onPointerCancel={(e) => onPointerEnd(e, true)}
              >
                {content(item)}
              </span>
              <span className={styles.moveButtons}>
                <IconButton icon="ChevronUp" label={moveUpLabel(item)} data-move={`${id}:up`} disabled={i === 0} onClick={() => move(id, -1)} />
                <IconButton icon="ChevronDown" label={moveDownLabel(item)} data-move={`${id}:down`} disabled={i === order.length - 1} onClick={() => move(id, 1)} />
              </span>
            </li>
          );
        })}
      </ListCard>
    </div>
  );
}
