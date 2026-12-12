import { useEffect, useState } from "react";

/**
 * Today in this browser's time zone (YYYY-MM-DD). Its own module so Overview, Budgets and Saving can use it without
 * pulling the Transactions screen into their bundles.
 */
export function localToday(now = new Date()): string {
  const p = (n: number) => String(n).padStart(2, "0");
  return `${now.getFullYear()}-${p(now.getMonth() + 1)}-${p(now.getDate())}`;
}

/** Milliseconds from [now] to just past the next local midnight. */
export function msToNextDay(now = new Date()): number {
  const next = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1, 0, 0, 1);
  return Math.max(1_000, next.getTime() - now.getTime());
}

/**
 * [localToday], kept current while the page is open (shared `LocalDateTicker`; Upcoming plan §2.6): re-read when the
 * tab comes back (`visibilitychange`), on window focus, and by a timer at local midnight. A sleeping laptop's timer may
 * fire late; coming back to the tab re-reads it anyway.
 */
export function useLocalToday(): string {
  const [today, setToday] = useState(() => localToday());
  useEffect(() => {
    const check = () => setToday(localToday());
    let timer = 0;
    const schedule = () => {
      timer = window.setTimeout(() => {
        check();
        schedule();
      }, msToNextDay());
    };
    schedule();
    const onVisible = () => {
      if (document.visibilityState === "visible") check();
    };
    document.addEventListener("visibilitychange", onVisible);
    window.addEventListener("focus", check);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
      window.removeEventListener("focus", check);
    };
  }, []);
  return today;
}
