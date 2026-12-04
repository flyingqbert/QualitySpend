import type { KeyboardEvent } from "react";

/**
 * Arrow-key focus movement between `selector` items inside a group (radio groups, tab lists). Returns the newly
 * focused element, or null when the key wasn't a movement key.
 */
export function moveFocus(e: KeyboardEvent<HTMLElement>, selector: string, orientation: "vertical" | "horizontal"): HTMLElement | null {
  const next = orientation === "vertical" ? ["ArrowDown"] : ["ArrowRight"];
  const prev = orientation === "vertical" ? ["ArrowUp"] : ["ArrowLeft"];
  if (![...next, ...prev, "Home", "End"].includes(e.key)) return null;
  const items = Array.from(e.currentTarget.querySelectorAll<HTMLElement>(selector)).filter((el) => !el.hasAttribute("disabled"));
  if (items.length === 0) return null;
  const i = items.indexOf(document.activeElement as HTMLElement);
  let target: HTMLElement | undefined;
  if (e.key === "Home") target = items[0];
  else if (e.key === "End") target = items[items.length - 1];
  else if (next.includes(e.key)) target = items[(i + 1) % items.length];
  else target = items[(i - 1 + items.length) % items.length];
  e.preventDefault();
  target?.focus();
  return target ?? null;
}
