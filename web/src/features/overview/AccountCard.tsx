"use client";

import type { Overview } from "@/data/overview";
import {
  bankLogo,
  banksSummary,
  connectionSyncDetail,
  connectionTitle,
  overviewFixA11y as fixA11y,
  overviewManageConnection as manageConnection,
  sortConnections,
} from "@/display";
import { BanksStatusLine, OwnerFixesNote, SyncRow } from "@/features/accounts/BanksParts";
import { banksExpandedStore, useBanksExpanded } from "@/features/accounts/expandedBanks";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import { Icon, NavigationRow } from "@/ui";
import { OVERVIEW } from "./strings";
import styles from "./OverviewScreen.module.css";

type Connection = Overview["connections"][number];

/**
 * The account card, last on Overview. 0 or 1 bank: today's rows. 2+ banks: one summary header (`banksSummary`) that
 * opens in place to every bank as a plain, indented status row (remembered per browser); collapsed, the banks needing re-auth stay pinned under
 * it (each with its Fix, or a member's owner-fixes note); "Manage banks" (Accounts, its Banks summary opened) always last. Sync every bank is the
 * page header's Sync now, so the card's words never say "syncing…".
 */
export function AccountCard({ connections, now, canFix, ownerName }: { connections: readonly Connection[]; now: Date; canFix: boolean; ownerName: string | null }) {
  const plaid = usePlaidLink();
  const [expanded, toggle] = useBanksExpanded("overview");
  const summary = banksSummary(connections, canFix, false, now);
  const row = (c: Connection, pinned: boolean) => {
    const name = connectionTitle(c);
    const reauth = c.status === "needs_reauth";
    return (
      <SyncRow
        key={c.id}
        title={name}
        reauth={reauth}
        detail={reauth ? null : connectionSyncDetail(c, now)}
        fixing={isPreparing(plaid.preparing, { kind: "fix", itemId: c.id })}
        onFix={canFix ? () => plaid.fix(c.id) : undefined}
        fixLabel={fixA11y(name)}
        openHref={pinned ? undefined : "/accounts/"}
        openLabel={manageConnection(name)}
        pinned={pinned}
        logo={bankLogo(c)}
      />
    );
  };
  if (!summary) {
    return (
      <ul className={`${styles.listCard} ${styles.rows}`} aria-label={OVERVIEW.syncSection}>
        {connections.map((c) => row(c, false))}
      </ul>
    );
  }
  const sorted = sortConnections(connections);
  const pinnedIds = new Set(summary.pinned.map((b) => b.id));
  const listId = "banks-list-overview";
  return (
    <div role="group" className={`${styles.listCard} ${styles.rows}`} aria-label={OVERVIEW.syncSection}>
      <NavigationRow
        title={summary.title}
        leading={<Icon name="Accounts" size={22} className={styles.mutedIcon} />}
        supporting={<BanksStatusLine summary={summary} compact />}
        accessibilityLabel={summary.accessibilityLabel}
        expanded={expanded}
        controls={listId}
        onClick={toggle}
      />
      <ul id={listId} hidden={!expanded} className={styles.rows} aria-label={summary.title}>
        {sorted.map((c) => (
          // Plain status rows: no Fix (the pinned rows and the top card have it), no chevron ("Manage banks" is below).
          <SyncRow
            key={c.id}
            title={connectionTitle(c)}
            reauth={c.status === "needs_reauth"}
            detail={c.status === "needs_reauth" ? null : connectionSyncDetail(c, now)}
            fixing={false}
            fixLabel=""
            indented
            logo={bankLogo(c)}
          />
        ))}
      </ul>
      {!expanded && summary.pinned.length > 0 ? (
        <ul className={styles.rows} aria-label={summary.status}>
          {sorted.filter((c) => pinnedIds.has(c.id)).map((c) => row(c, true))}
        </ul>
      ) : null}
      {!expanded && summary.ownerNoteCount > 0 && ownerName ? <OwnerFixesNote count={summary.ownerNoteCount} ownerName={ownerName} /> : null}
      {/* Opens Accounts with its Banks summary expanded: written before the navigation so Accounts reads it open. */}
      <NavigationRow
        title={OVERVIEW.manageBanks}
        href="/accounts/"
        accessibilityLabel={OVERVIEW.manageBanksA11y}
        onClick={() => banksExpandedStore.setExpanded("accounts", true)}
      />
    </div>
  );
}
