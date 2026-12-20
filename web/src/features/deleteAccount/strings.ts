/**
 * The public "Delete your account" page (/delete-account/): the deletion link Google Play asks for, readable without
 * the app or a session. What it says is deleted mirrors AccountDeletionService (backend) and Accounts' delete dialog
 * (ACCOUNTS.deleteBody); change them together.
 */
export const SUPPORT_EMAIL = "support@channelqdevelopment.com";

export const DELETE_ACCOUNT_PAGE = {
  pageTitle: "Delete your account · QualitySpend",
  title: "Delete your QualitySpend account",
  intro: "You can delete your account and its data at any time, from the app or the website. This can't be undone.",

  inAppTitle: "In the app",
  inAppSteps: ["Open Accounts.", "Tap Delete account.", "Tap Delete my account to confirm."],

  onWebTitle: "On the web",
  onWebText: "Sign in, open Accounts, then choose Delete account.",
  signIn: "Sign in",

  deletedTitle: "What's deleted",
  deleted: [
    "Your banks are unlinked at Plaid, so no new transactions are fetched.",
    "Every transaction, category, budget, rule, label, bill and retirement entry is deleted.",
    "Every device signed in to the account is signed out.",
  ],
  familyOwner:
    "If you started a family, the family's data is deleted too. Each person you invited keeps their sign-in and gets a new, empty account.",
  familyMember: "If you joined someone's family, only your account is deleted. The family's data stays with the person who started it.",

  keptTitle: "What's kept, and for how long",
  kept: [
    "Copies in our database backups are removed within 7 days.",
    "A note that the account was deleted is kept for 30 days, so an old sign-in can't reopen it.",
    "Your sign-in record (your email address and how you sign in) stays with our sign-in provider. Email us to remove it too.",
  ],

  helpTitle: "Can't sign in?",
  helpText: "Email us from the address you sign in with, and we'll delete your account for you.",
} as const;
