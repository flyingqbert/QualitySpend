/**
 * Overview's static labels, as Android's `strings_overview.xml`. Sentences with a count, a name or a state are the
 * shared `OverviewDisplay` (`src/display/overview.ts`, golden-tested).
 */
export const OVERVIEW = {
  title: "Overview",
  loading: "Loading overview",
  recent: "Recent transactions",
  topCategories: "Top categories",
  seeBudgets: "See all budgets",
  topCategoriesEmpty: "No spending yet this month.",
  saving: "Saving",
  allGoals: "All goals",
  reviewAll: "Review all",
  confirm: "Confirm",
  choose: "Choose",
  caughtUp: "All caught up. Nothing needs review.",
  retirementTitle: "Retirement",
  retirementBody: "See what your savings pay each month in retirement.",
  retirementAdd: "Add a person",
  retirementAddA11y: "Add a person to Retirement",
  syncSection: "Bank sync status",
  fix: "Fix",
  reauthBody: "Syncing is paused",
  reauthAction: "Fix connection",
  linkTitle: "Link your bank",
  linkBody: "Connect your card once and transactions show up on every device.",
  linkAction: "Link a bank account",
  syncNow: "Sync now",
  syncing: "Syncing…",
} as const;
