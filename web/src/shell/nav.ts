import type { IconName } from "@/ui";

export interface NavItem {
  label: string;
  href: string;
  icon: IconName;
  /** One of the phone's four bottom tabs (Android's tabs); the rest are reached from Overview and Accounts. */
  tab?: boolean;
  /** A count beside the label: "review" = the needs-review count. */
  badge?: "review";
}

/** PLAN §3: the sidebar (desktop), icon rail (tablet) and bottom tabs (phone). */
export const NAV_ITEMS: readonly NavItem[] = [
  { label: "Overview", href: "/", icon: "Overview", tab: true },
  { label: "Review", href: "/review/", icon: "CheckCircle", badge: "review" },
  { label: "Transactions", href: "/transactions/", icon: "Transactions", tab: true },
  { label: "Budgets", href: "/budgets/", icon: "Budgets", tab: true },
  { label: "Rules", href: "/rules/", icon: "Rules" },
  { label: "Retirement", href: "/retirement/", icon: "Calendar" },
  { label: "Accounts", href: "/accounts/", icon: "Accounts", tab: true },
];

/** "/accounts/" and "/accounts" are the same page; "/" matches itself, Year in review and Upcoming (opened from Overview). */
export function isActive(pathname: string, href: string): boolean {
  const norm = (p: string) => (p.length > 1 ? p.replace(/\/+$/, "") : p);
  const path = norm(pathname);
  const target = norm(href);
  return target === "/" ? path === "/" || path === "/year" || path === "/upcoming" : path === target || path.startsWith(`${target}/`);
}
