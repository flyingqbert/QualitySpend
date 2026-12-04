/**
 * Accounts' static labels, as Android's `strings_accounts.xml`. Sentences with a name, a count or a state are the
 * shared `AccountsDisplay` and the card/row formatters (`src/display/accounts.ts`, golden-tested).
 */
export const ACCOUNTS = {
  title: "Accounts",
  banks: "Banks",
  loading: "Loading accounts",
  fixConnection: "Fix connection",
  openingPlaid: "Opening Plaid…",
  syncingNow: "Syncing now…",
  syncNow: "Sync now",
  syncing: "Syncing…",
  inApp: "Accounts in QualitySpend",
  manage: "Manage Plaid accounts",
  accountSettings: "Account settings",
  noBalance: "No balance",
  done: "Done",
  showInApp: "Show in QualitySpend",
  countInOverview: "Count in Overview & budgets",
  countInOverviewDesc: "Off: still in Transactions and search, left out of Overview and budget totals",
  creditLimit: "Credit limit",
  creditLimitPlaceholder: "5,000.00",
  saveLimit: "Save limit",
  saving: "Saving…",
  removeLimit: "Remove limit",
  /** Under the last shown account's locked switch (why it can't be turned off). */
  keepOneShown: "Keep at least one account shown",
  manageNote: "Hidden accounts keep syncing but are left out of transactions and budgets.",
  linkAnother: "Link another account",
  linkNote: "Linked once for your whole account — your other devices see it automatically.",
  /** Institution name when Plaid didn't send one (Manage Plaid accounts group heading). */
  bankFallback: "Bank",
} as const;
