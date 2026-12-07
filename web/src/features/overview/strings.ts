/**
 * Overview's static labels, as Android's `strings_overview.xml`. Sentences with a count, a name or a state are the
 * shared `OverviewDisplay` (`src/display/overview.ts`, golden-tested).
 */
export const OVERVIEW = {
  title: "Overview",
  loading: "Loading overview",
  topCategories: "Top categories",
  seeBudgets: "See all budgets",
  topCategoriesEmpty: "No spending yet this month.",
  saving: "Saving",
  allGoals: "All goals",
  retirementTitle: "Retirement",
  retirementBody: "See what your savings pay each month in retirement.",
  retirementAdd: "Add a person",
  retirementAddA11y: "Add a person to Retirement",
  syncSection: "Bank sync status",
  fix: "Fix",
  /** The account card's footer with 2+ banks (opens Accounts). */
  manageBanks: "Manage banks",
  manageBanksA11y: "Manage banks in Accounts",
  reauthBody: "Syncing is paused",
  reauthAction: "Fix connection",
  linkTitle: "Link your bank",
  linkBody: "Connect your card once and transactions show up on every device.",
  syncNow: "Sync now",
  syncing: "Syncing…",
} as const;
