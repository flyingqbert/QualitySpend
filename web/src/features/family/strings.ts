/**
 * Family's words, as Android's `strings_family.xml` (keep them in step). The shared sentences (invite codes, expiry,
 * display names, error messages) are `src/display/family.ts` and `src/api/errors.ts`, golden-tested.
 */
export const FAMILY = {
  row: "Family",
  rowPeople: (n: number) => `${n} ${n === 1 ? "person" : "people"}`,
  title: "Family",
  loading: "Loading family",
  people: "People",
  invites: "Invites",
  you: "You",
  owner: "Owner",
  joined: (date: string) => `Joined ${date}`,
  remove: "Remove",
  removeA11y: (name: string) => `Remove ${name} from the family`,
  withdraw: "Withdraw",
  withdrawA11y: (email: string) => `Withdraw the invite for ${email}`,
  inviteSomeone: "Invite someone",
  ownerNote:
    "Everyone in the family sees and edits the same purchases, budgets and goals. Only you link banks, change account settings and invite people.",
  memberNote: (owner: string) => `${owner} links banks, changes account settings and invites people. Everything else you both can do.`,
  join: "Join a family",
  joinSubtitle: "Have an invite code from someone else?",
  leave: "Leave family",
  leaveTitle: (owner: string) => `Leave ${owner}'s family?`,
  leaveBody: (owner: string) =>
    `You stop seeing the family's purchases, budgets and goals, and your view switches to a fresh, empty account. ${owner} can invite you again.`,
  leaveConfirm: "Leave",
  leaving: "Leaving…",
  removeTitle: (name: string) => `Remove ${name}?`,
  removeBody: (name: string) => `${name} stops seeing the family's data and gets a fresh, empty account. You can invite them again.`,
  left: "You left the family. This is a fresh, empty account.",
  removed: (name: string) => `${name} was removed from the family.`,
  withdrawn: (email: string) => `Invite for ${email} withdrawn.`,

  // Invite dialog
  inviteTitle: "Invite someone",
  inviteBody: "They sign in with this email, then enter the code or scan the QR code. It works for 7 days, only for that email.",
  inviteEmail: "Email",
  inviteEmailPlaceholder: "name@example.com",
  inviteEmailRequired: "Enter their email address.",
  inviteCreate: "Create invite",
  inviteCreating: "Creating…",
  inviteReadyTitle: "Invite ready",
  inviteReadySubtitle: (email: string) => `For ${email}`,
  inviteCodeLabel: "Invite code",
  inviteCodeA11y: (spelled: string) => `Invite code ${spelled}`,
  inviteQrA11y: "QR code with the invite link",
  inviteHow: "On their phone: Accounts › Family › Join a family, or open the link you share.",
  /** Web: the browser has no share sheet everywhere, so the link is copied (Android: Share invite). */
  copyLink: "Copy link",
  linkCopied: "Invite link copied.",
  copyFailed: "Couldn't copy. Select the code instead.",
  inviteDone: "Done",

  // Join
  joinTitle: "Join a family",
  joinBody: "Enter the code from your invite.",
  joinCode: "Invite code",
  joinCodePlaceholder: "ABCD-EFGH",
  joinContinue: "Continue",
  joinConfirmTitle: "Join this family?",
  joinConfirmCode: (code: string) => `Code ${code}`,
  joinConfirmBody:
    "You'll see and edit the family's purchases, budgets and goals. This account's own categories, budgets, rules and labels are replaced, and they don't come back if you leave.",
  joinConfirm: "Join family",
  joining: "Joining…",
  joinBack: "Change code",
  joinInvalid: "That code didn't work. It may have expired or been used, or the invite is for another email. Ask for a new one.",
  joinHasBanks: "Unlink your banks first (Accounts). Joining replaces this account's data, so it can't have a bank linked.",
  joinAlreadyMember: "You're already in a family. Leave it first (Accounts › Family) to join another.",
  joinedMessage: (owner: string) => `You joined ${owner}'s family.`,
  /** Sign in, when an invite link was opened signed out (web only). */
  signInForInvite: "Sign in with the email your invite was sent to. You'll come back to it after.",
  openFamily: "Open Family",

  // Elsewhere
  haveCode: "Have an invite code?",
  noBankTitle: "No bank linked yet",
  noBankBody: (owner: string) => `${owner} links banks for the family. Purchases show here once they do.`,
  /** [n] banks need re-auth (default 1): "it", or "them" for 2+ (the connected banks summary). */
  ownerFixes: (owner: string, n: number = 1) => `${owner} can reconnect ${n > 1 ? "them" : "it"} in Accounts.`,
  ownerFallback: "The family's owner",
  ownerManagesBanks: (owner: string) => `${owner} manages the family's banks and account settings.`,

  // Delete account
  deleteBodyOwner:
    "Your banks are unlinked at Plaid, and every transaction, category, budget, rule and label is deleted, for everyone in your family too. People who joined get a fresh, empty account. Every device is signed out. This can't be undone.",
  deleteBodyMember: (owner: string) =>
    `You leave ${owner}'s family and your sign-in is deleted. The family's data stays with ${owner}. Every device of yours is signed out. This can't be undone.`,
  deleteBodyMemberGeneric:
    "You leave the family and your sign-in is deleted. The family's data stays with its owner. Every device of yours is signed out. This can't be undone.",
} as const;

/** Screen readers read a code one character at a time ("K 7 M P 2 Q X R"), not as a word. */
export const spelledCode = (code: string): string => [...code.replaceAll("-", "")].join(" ");
