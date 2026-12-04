/**
 * Today in this browser's time zone (YYYY-MM-DD). Its own module so Overview, Budgets and Saving can use it without
 * pulling the Transactions screen into their bundles.
 */
export function localToday(now = new Date()): string {
  const p = (n: number) => String(n).padStart(2, "0");
  return `${now.getFullYear()}-${p(now.getMonth() + 1)}-${p(now.getDate())}`;
}
