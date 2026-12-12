/**
 * Upcoming's own labels, as Android's `strings_upcoming.xml` (screen-reader text). Words the apps also show (titles,
 * dates, amounts, sections, notes, toasts) are shared `UpcomingDisplay`'s (`src/display/upcomingWords.ts`, golden-tested).
 */
export const UPCOMING_WEB = {
  back: "Back to Overview",
  loading: "Loading upcoming charges",
  chargesLoading: "Loading recent charges",
  retryA11y: "Try loading upcoming charges again",
  chargesRetryA11y: "Try loading recent charges again",
  bringBackA11y: (merchant: string) => `Bring back ${merchant}`,
  hiddenA11y: (n: number) => `Not recurring, ${n} ${n === 1 ? "merchant" : "merchants"} hidden`,
  recentCharges: "Recent charges",
} as const;
