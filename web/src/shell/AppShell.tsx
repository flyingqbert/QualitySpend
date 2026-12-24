"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, type ReactNode } from "react";
import { fromCode } from "@/api/errors";
import { rememberReturnTo } from "@/auth/returnTo";
import { DEFAULT_API_BASE } from "@/config";
import { useSession } from "@/auth/SessionProvider";
import { useMe } from "@/data/account";
import { useReviewCount } from "@/data/transactions";
import { reviewQueueCount } from "@/display";
import { BankLogoBase, Button, ButtonLink, Card, Icon, Kbd, SkeletonList } from "@/ui";
import { chordText, HELP_SHORTCUT, PALETTE_SHORTCUT } from "@/ui/keys";
import { useShortcuts } from "@/ui/shortcuts";
import { CommandsProvider, useCommands } from "./commands";
import { isActive, NAV_ITEMS, type NavItem } from "./nav";
import { useIsMac } from "./platform";
import { useNewVersion } from "./useNewVersion";
import { WelcomeHost } from "./WelcomeHost";
import styles from "./AppShell.module.css";

/**
 * The signed-in app frame (PLAN §3, §4): sidebar ≥ 1024px, icon rail 640–1023px, bottom tabs below 640px; a skip
 * link, one `main`, and the 426 / new-version banners. Signed out → Sign in.
 */
export function AppShell({ children }: { children: ReactNode }) {
  const { status, ended, upgradeRequired, session } = useSession();
  const router = useRouter();
  const newVersion = useNewVersion();

  // Not signed in on arrival → Sign in (an invite link comes back here after). After endSession, it has already gone
  // there (with the reason).
  useEffect(() => {
    if (status === "signedOut" && !ended) {
      rememberReturnTo(window.location.pathname + window.location.search);
      router.replace("/sign-in/");
    }
  }, [status, ended, router]);

  const commands = status === "signedIn" && !upgradeRequired;
  return (
    // The palette and help need the API, and stay shut while the 426 banner blocks the app.
    <CommandsProvider enabled={commands}>
      <div className={styles.shell}>
        <a href="#main" className={styles.skip}>
          Skip to content
        </a>
        <SideNav signedIn={status === "signedIn"} commands={commands} />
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
            {/* Bank logo URLs are relative to the session's API (same origin in production: CSP img-src 'self'). */}
            {status === "signedIn" ? (
              <BankLogoBase.Provider value={session?.apiBase ?? DEFAULT_API_BASE}>
                <WelcomeHost>{children}</WelcomeHost>
              </BankLogoBase.Provider>
            ) : (
              <SkeletonList rows={4} />
            )}
          </main>
        </div>
        <PhoneTabs />
      </div>
    </CommandsProvider>
  );
}

function SideNav({ signedIn, commands }: { signedIn: boolean; commands: boolean }) {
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
      {commands ? <JumpTo /> : null}
      {signedIn ? <WhoAmI commands={commands} /> : null}
    </nav>
  );
}

/** The wireframe's "Jump to… ⌘K" at the foot of the sidebar (an icon over "Jump to" on the tablet rail). */
function JumpTo() {
  const { openPalette } = useCommands();
  const mac = useIsMac();
  return (
    <button type="button" className={`${styles.navItem} ${styles.jump}`} onClick={openPalette} aria-haspopup="dialog">
      <Icon name="Search" size={20} />
      <span className={styles.navLabel}>Jump to…</span>
      {mac === null ? null : (
        <span className={styles.navKbd}>
          <Kbd>{chordText(PALETTE_SHORTCUT.caps, mac)}</Kbd>
        </span>
      )}
    </button>
  );
}

/** "Shortcuts ?" under the name (desktop), while single-key shortcuts are on: opens the help. */
function ShortcutsLink() {
  const { openHelp } = useCommands();
  const [on] = useShortcuts();
  if (!on) return null;
  return (
    <button type="button" className={styles.shortcuts} onClick={openHelp} aria-haspopup="dialog">
      Shortcuts <Kbd>{HELP_SHORTCUT.caps[0]!}</Kbd>
    </button>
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
function WhoAmI({ commands }: { commands: boolean }) {
  const { session } = useSession();
  const me = useMe();
  const name = me.data?.displayName ?? me.data?.email ?? session?.devUser ?? null;
  if (!session) return null;
  return (
    <div className={styles.me}>
      <p className={styles.meText}>{[name, session.deviceName].filter(Boolean).join(" · ")}</p>
      {commands ? <ShortcutsLink /> : null}
    </div>
  );
}

function PhoneTabs() {
  const pathname = usePathname();
  return (
    // data-tab-bar: global.css keeps scrolled-into-view content and toasts clear of it.
    <nav aria-label="Main" className={styles.tabs} data-tab-bar="">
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

/**
 * Each page's one h1, with optional actions on the right (they wrap under the title when there's no room). [fill]: on
 * a phone, actions that wrap share each line's width, so a wrapped last button isn't left alone at the start.
 */
export function PageHeader({ title, actions, fill = false }: { title: string; actions?: ReactNode; fill?: boolean }) {
  return (
    <header className={styles.pageHeader}>
      <h1 className={styles.pageTitle}>{title}</h1>
      {actions ? <div className={`${styles.pageActions} ${fill ? styles.fill : ""}`}>{actions}</div> : null}
    </header>
  );
}

/** A page's way back, first in its header's actions ("Back to budgets"): its text lines up with the page's edge. */
export function BackLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <ButtonLink href={href} variant="text" icon="ChevronLeft" className={styles.back}>
      {children}
    </ButtonLink>
  );
}
