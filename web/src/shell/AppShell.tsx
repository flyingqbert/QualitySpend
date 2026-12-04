"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, type ReactNode } from "react";
import { fromCode } from "@/api/errors";
import { useSession } from "@/auth/SessionProvider";
import { useMe } from "@/data/account";
import { useReviewCount } from "@/data/transactions";
import { reviewQueueCount } from "@/display";
import { Button, Card, Icon, SkeletonList } from "@/ui";
import { isActive, NAV_ITEMS, type NavItem } from "./nav";
import { useNewVersion } from "./useNewVersion";
import styles from "./AppShell.module.css";

/**
 * The signed-in app frame (PLAN §3, §4): sidebar ≥ 1024px, icon rail 640–1023px, bottom tabs below 640px; a skip
 * link, one `main`, and the 426 / new-version banners. Signed out → Sign in.
 */
export function AppShell({ children }: { children: ReactNode }) {
  const { status, ended, upgradeRequired } = useSession();
  const router = useRouter();
  const newVersion = useNewVersion();

  // Not signed in on arrival → Sign in. After endSession, it has already gone there (with the reason).
  useEffect(() => {
    if (status === "signedOut" && !ended) router.replace("/sign-in/");
  }, [status, ended, router]);

  return (
    <div className={styles.shell}>
      <a href="#main" className={styles.skip}>
        Skip to content
      </a>
      <SideNav signedIn={status === "signedIn"} />
      <div className={styles.column}>
        {upgradeRequired || newVersion ? (
          // Outside `main`, which is inert while the 426 banner shows; aligned with the page content.
          <div className={styles.bannerWrap}>
            {upgradeRequired ? (
              <Banner role="alert" message={fromCode(426, "upgrade_required", null).message} />
            ) : (
              <Banner role="status" message="A new version of QualitySpend is ready." />
            )}
          </div>
        ) : null}
        <main id="main" tabIndex={-1} className={styles.main} inert={upgradeRequired || undefined}>
          {status === "signedIn" ? children : <SkeletonList rows={4} />}
        </main>
      </div>
      <PhoneTabs />
    </div>
  );
}

function SideNav({ signedIn }: { signedIn: boolean }) {
  const pathname = usePathname();
  return (
    <nav aria-label="Main" className={styles.side}>
      <Link href="/" className={styles.brand}>
        QualitySpend
      </Link>
      <ul className={styles.navList}>
        {NAV_ITEMS.map((item) => {
          const active = isActive(pathname, item.href);
          return (
            <li key={item.href}>
              {item.badge === "review" && signedIn ? (
                <ReviewNavLink item={item} active={active} />
              ) : (
                <Link href={item.href} className={styles.navItem} aria-current={active ? "page" : undefined}>
                  <Icon name={item.icon} size={20} />
                  <span className={styles.navLabel}>{item.label}</span>
                </Link>
              )}
            </li>
          );
        })}
      </ul>
      {signedIn ? <WhoAmI /> : null}
    </nav>
  );
}

/** Review with the needs-review count (the server's; hidden at 0 or until it loads), read as "Review, 6 to review". */
function ReviewNavLink({ item, active }: { item: NavItem; active: boolean }) {
  const n = useReviewCount().data?.count ?? 0;
  return (
    <Link
      href={item.href}
      className={styles.navItem}
      aria-current={active ? "page" : undefined}
      aria-label={n > 0 ? `${item.label}, ${reviewQueueCount(n)}` : undefined}
    >
      <Icon name={item.icon} size={20} />
      <span className={styles.navLabel}>{item.label}</span>
      {n > 0 ? (
        <span className={styles.badge} aria-hidden="true">
          {n}
        </span>
      ) : null}
    </Link>
  );
}

/** "Matt · Chrome on Mac" at the foot of the sidebar. */
function WhoAmI() {
  const { session } = useSession();
  const me = useMe();
  const name = me.data?.displayName ?? me.data?.email ?? session?.devUser ?? null;
  if (!session) return null;
  return <p className={styles.me}>{[name, session.deviceName].filter(Boolean).join(" · ")}</p>;
}

function PhoneTabs() {
  const pathname = usePathname();
  return (
    <nav aria-label="Main" className={styles.tabs}>
      <ul className={styles.tabList}>
        {NAV_ITEMS.filter((i) => i.tab).map((item) => {
          const active = isActive(pathname, item.href);
          return (
            <li key={item.href}>
              <Link href={item.href} className={styles.tab} aria-current={active ? "page" : undefined}>
                <Icon name={item.icon} size={22} />
                <span>{item.label}</span>
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}

function Banner({ role, message }: { role: "alert" | "status"; message: string }) {
  return (
    <Card padding="none" className={styles.banner} role={role}>
      <Icon name="Sync" size={18} className={styles.bannerIcon} />
      <p className={styles.bannerText}>{message}</p>
      <Button variant="primary" size="small" onClick={() => window.location.reload()}>
        Reload
      </Button>
    </Card>
  );
}

/** Each page's one h1, with optional actions on the right (they wrap under the title when there's no room). */
export function PageHeader({ title, actions }: { title: string; actions?: ReactNode }) {
  return (
    <header className={styles.pageHeader}>
      <h1 className={styles.pageTitle}>{title}</h1>
      {actions ? <div className={styles.pageActions}>{actions}</div> : null}
    </header>
  );
}
