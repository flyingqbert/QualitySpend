/**
 * Whether the split page was opened from inside the app (the detail's Split row) in this page load. If so, leaving it
 * goes back in history (to the detail, open again); a split page loaded directly goes to the transaction instead of
 * back out of the app.
 */
export const splitNav = { fromApp: false };

/** Where a directly loaded split page goes when it's done: the transaction's detail. */
export const transactionHref = (id: string | null) => (id ? `/transactions/?tx=${encodeURIComponent(id)}` : "/transactions/");
