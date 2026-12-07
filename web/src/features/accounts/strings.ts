/**
 * Accounts' static labels, as Android's `strings_accounts.xml`. Sentences with a name, a count or a state are the
 * shared `AccountsDisplay` and the card/row formatters (`src/display/accounts.ts`, golden-tested).
 */
export const ACCOUNTS = {
  manageCategories: "Manage categories",
  /** 529 projection: the chart's name, its key's list name, the table's caption and the month grid's hint. */
  projectionChart: "Projected balance",
  chartKey: "Key",
  projectionTable: "Projected balance by year",
  exampleMonth: "Example",
  hideBalances: "Hide balances",
  hideBalancesDesc: "Bank balances and retirement amounts stay hidden on this device until you tap the eye.",
  /** An account row's Eye (masked / peeking). */
  showBalanceFor: (account: string) => `Show balance for ${account}`,
  hideBalanceFor: (account: string) => `Hide balance for ${account}`,
  title: "Accounts",
  banks: "Banks",
  loading: "Loading accounts",
  fixConnection: "Fix connection",
  openingPlaid: "Opening Plaid…",
  syncingNow: "Syncing now…",
  /** A pinned re-auth row under the banks summary: "Needs re-auth · syncing paused". */
  syncingPaused: "syncing paused",
  syncNow: "Sync now",
  syncing: "Syncing…",
  inApp: "Accounts in QualitySpend",
  manage: "Manage Plaid accounts",
  accountSettings: "Account settings",
  noBalance: "No balance",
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
  settings: "Settings",
  appearance: "Appearance",
  devices: "Signed-in devices",
  /** The section holding Delete account. */
  account: "Account",
  keyboard: "Keyboard",
  shortcuts: "Keyboard shortcuts",
  shortcutsDesc: "Single keys in Review and Transactions (J, K, digits, C, X, /). Turn off if they get in the way of a screen reader or voice control.",
  loadingDevices: "Loading devices",
  signOut: "Sign out",
  signingOut: "Signing out…",
  signOutThis: "Sign out of this device",
  signOutThisTitle: "Sign out of this device?",
  signOutThisBody: "Your other devices stay signed in. Your bank stays linked.",
  /** "Sign out all 4 browsers" confirm body (the title is the shared `BulkSignOut.confirmTitle`). */
  signOutGroupBody: "They'll need to sign in again. This device stays signed in.",
  signOutOtherTitle: (name: string) => `Sign out ${name}?`,
  signOutOtherBody: "It will need to sign in again. Nothing else changes.",
  signOutDevice: (name: string) => `Sign out ${name}`,
  deviceSignedOut: (name: string) => `${name} is signed out.`,
  deleteAccount: "Delete account",
  deleteTitle: "Delete your account?",
  deleteBody:
    "Your banks are unlinked at Plaid, and every transaction, category, budget, rule and label is deleted. Every device is signed out. This can't be undone.",
  deleteAfter: "You can sign in again later to start a new, empty account.",
  deleteConfirm: "Delete my account",
  deleting: "Deleting…",
} as const;
