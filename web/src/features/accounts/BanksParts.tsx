"use client";

import type { BankLogo, BanksSummary } from "@/display";
import { FAMILY } from "@/features/family/strings";
import { OVERVIEW } from "@/features/overview/strings";
import { BankLogoTile, Button, ConnectionStatusText, Icon, IconLink, useLargeText } from "@/ui";
import { ACCOUNTS } from "./strings";
import styles from "./BanksParts.module.css";

/**
 * Pieces of the connected banks summary (design/connected-banks/plan.md) shared by Overview's account card and Accounts'
 * Banks section, as Android's `feature/common/Banks.kt`.
 */

/**
 * One bank as a row (`SyncRow`): bank logo (or the muted bank icon), title and compact status, then Fix (re-auth with [onFix]) or the
 * chevron link ([openHref]). A member's re-auth row passes no [onFix]. [pinned]: a row under the summary (at large text
 * its Fix moves under the text). [showSyncPaused]: Accounts' pinned rows say "Needs re-auth · syncing paused".
 * [indented]: Overview's expanded summary rows: plain status rows (pass no [onFix] / [openHref]) whose icon lines up
 * under the summary header's title. [logo]: the bank's logo tile (`bankLogo`) in the 28px leading slot, also on re-auth
 * rows (the ⚠ status text carries the state); none or not loaded: the muted bank icon centered in that slot.
 */
export function SyncRow({
  title,
  reauth,
  detail,
  fixing,
  onFix,
  fixLabel,
  openHref,
  openLabel,
  pinned = false,
  showSyncPaused = false,
  indented = false,
  logo = null,
}: {
  title: string;
  reauth: boolean;
  detail: string | null;
  fixing: boolean;
  onFix?: () => void;
  fixLabel: string;
  openHref?: string;
  openLabel?: string;
  pinned?: boolean;
  showSyncPaused?: boolean;
  indented?: boolean;
  logo?: BankLogo | null;
}) {
  const shownDetail = reauth && showSyncPaused ? ACCOUNTS.syncingPaused : detail;
  // Large text: a pinned row's Fix moves under the text, start-aligned (today's rows keep their layout).
  const { probeRef, large } = useLargeText();
  const fix =
    reauth && onFix ? (
      <Button size="small" aria-label={fixLabel} onClick={onFix} loading={fixing} loadingText={ACCOUNTS.openingPlaid}>
        {OVERVIEW.fix}
      </Button>
    ) : null;
  return (
    <li className={[styles.syncRow, pinned ? styles.pinned : null, pinned && large ? styles.stacked : null, indented ? styles.indented : null, indented && large ? styles.topAligned : null].filter(Boolean).join(" ")}>
      {pinned || indented ? <span ref={probeRef} className={styles.remProbe} aria-hidden="true" /> : null}
      <span className={styles.slot}>
        <BankLogoTile logo={logo} size="row" fallback={<Icon name="Accounts" size={22} className={styles.mutedIcon} />} />
      </span>
      <span className={styles.syncText}>
        <span className={styles.syncTitle}>{title}</span>
        <ConnectionStatusText state={reauth ? "needs_reauth" : "connected"} detail={shownDetail} compact />
      </span>
      {fix ? (
        pinned ? <span className={styles.fixSlot}>{fix}</span> : fix
      ) : openHref ? (
        <IconLink href={openHref} icon="ChevronRight" outlined label={openLabel ?? title} />
      ) : null}
    </li>
  );
}

/** The summary's status line: "✓ Connected · synced 3 hours ago" or "⚠ 1 of 3 needs attention · syncing…". */
export function BanksStatusLine({ summary, compact }: { summary: BanksSummary; compact: boolean }) {
  return <ConnectionStatusText state={summary.tone === "attention" ? "needs_reauth" : "connected"} label={summary.status} detail={summary.detail} compact={compact} />;
}

/** A member's note under the pinned re-auth rows: "Matt can reconnect it / them in Accounts." */
export function OwnerFixesNote({ count, ownerName }: { count: number; ownerName: string }) {
  return <p className={styles.note}>{FAMILY.ownerFixes(ownerName, count)}</p>;
}
