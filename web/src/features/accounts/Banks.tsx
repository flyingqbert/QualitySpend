"use client";

import { useState } from "react";
import { sortConnections, useConnections, useSyncConnection, type Account, type Connection } from "@/data/connections";
import { familyOwnerName, useCapabilities, useFamily } from "@/data/family";
import {
  ACCOUNTS_SYNC_FIX,
  accountsActiveSummary,
  accountsCreditUsedLabel,
  accountsFixLabel,
  accountsManageLabel,
  accountsSyncLabel,
  balanceDisplay,
  connectionDetail,
  connectionSourceText,
  connectionTitle,
  overviewSyncResult,
  type AccountBalanceDisplay,
} from "@/display";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import {
  BudgetProgressBar,
  Button,
  Card,
  ConnectionStatusText,
  EmptyState,
  ErrorState,
  Icon,
  InfoNote,
  InlineErrorBanner,
  LinkBankCard,
  OverByText,
  SkeletonList,
  useToast,
} from "@/ui";
import { FAMILY } from "@/features/family/strings";
import { AccountSettingsSheet, ManageAccountsSheet } from "./AccountSheets";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

/** Accounts shown in QualitySpend across every connection (the last one can't be turned off). */
export const shownCount = (list: readonly Connection[]): number => list.reduce((n, c) => n + c.accounts.filter((a) => a.shown).length, 0);

/**
 * The Banks column (Android `AccountsScreen` top half): re-auth cards first, then the rest; "Accounts in QualitySpend"
 * with each shown account's balance (a row opens its settings) and Manage Plaid accounts; or Link your bank when nothing
 * is linked yet.
 */
export function Banks() {
  const connections = useConnections();
  const plaid = usePlaidLink();
  const [settingsFor, setSettingsFor] = useState<string | null>(null);
  const [manageOpen, setManageOpen] = useState(false);
  const now = connections.dataUpdatedAt ? new Date(connections.dataUpdatedAt) : new Date();
  const list = connections.data ? sortConnections(connections.data) : null;
  const retry = () => void connections.refetch();
  // Owner-only parts follow `/me` (all off while it loads); a member is told who does them.
  const { capabilities: caps, me } = useCapabilities();
  const member = me !== undefined && caps.canLeaveFamily;
  const owner = familyOwnerName(me, useFamily().data) ?? FAMILY.ownerFallback;

  let body;
  if (!list) {
    body = connections.error ? (
      <ErrorState message={connections.error.readMessage} onRetry={retry} retrying={connections.isFetching} />
    ) : (
      <SkeletonList rows={3} label={ACCOUNTS.loading} />
    );
  } else if (list.length === 0) {
    body = (
      <>
        {connections.error ? <InlineErrorBanner message={connections.error.readMessage} onRetry={retry} /> : null}
        {caps.canManageBanks ? (
          <LinkBankCard onLink={plaid.link} preparing={isPreparing(plaid.preparing, { kind: "new" })} />
        ) : member ? (
          <EmptyState title={FAMILY.noBankTitle} body={FAMILY.noBankBody(owner)} icon="Bank" />
        ) : (
          <SkeletonList rows={1} label={ACCOUNTS.loading} />
        )}
      </>
    );
  } else {
    const accounts = list.flatMap((c) => c.accounts);
    const shown = shownCount(list);
    body = (
      <>
        {connections.error ? <InlineErrorBanner message={connections.error.readMessage} onRetry={retry} /> : null}
        <section aria-labelledby="banks-title" className={styles.section}>
          <h2 id="banks-title" className={styles.sectionTitle}>
            {ACCOUNTS.banks}
          </h2>
          {list.map((c) => (
            <ConnectionCard key={c.id} connection={c} now={now} canFix={caps.canManageBanks} ownerName={member ? owner : null} />
          ))}
        </section>
        <Card as="section" title={ACCOUNTS.inApp} className={styles.inApp}>
          <p className={styles.summary}>{accountsActiveSummary(shown, accounts.length)}</p>
          <ul className={styles.balanceList}>
            {accounts
              .filter((a) => a.shown)
              .map((a) => (
                <BalanceRow key={a.id} model={balanceDisplay(a)} onOpen={caps.canEditAccountSettings ? () => setSettingsFor(a.id) : undefined} />
              ))}
          </ul>
          {/* A family member: the owner picks which accounts show and sets them up. */}
          {caps.canEditAccountSettings ? (
            <Button fullWidth onClick={() => setManageOpen(true)} aria-label={accountsManageLabel(shown, accounts.length)}>
              {ACCOUNTS.manage}
            </Button>
          ) : null}
        </Card>
        {member ? (
          <InfoNote icon="People">{FAMILY.ownerManagesBanks(owner)}</InfoNote>
        ) : caps.canManageBanks ? (
          <InfoNote icon="Devices">{ACCOUNTS.linkNote}</InfoNote>
        ) : null}
        {caps.canEditAccountSettings ? (
          <>
            <ManageAccountsSheet open={manageOpen} onOpenChange={setManageOpen} connections={list} />
            <AccountSettingsSheet account={findAccount(list, settingsFor)} onClose={() => setSettingsFor(null)} shownCount={shown} />
          </>
        ) : null}
      </>
    );
  }
  return <div className={styles.stack}>{body}</div>;
}

const findAccount = (list: readonly Connection[], id: string | null): Account | null =>
  id === null ? null : (list.flatMap((c) => c.accounts).find((a) => a.id === id) ?? null);

/** One linked bank: what it is, whether it syncs, and its one action (Sync now, or Fix when it needs re-auth). */
/** [ownerName]: a family member's owner (who reconnects it); null while `/me` loads (nothing owner-only shows). */
function ConnectionCard({ connection: c, now, canFix, ownerName }: { connection: Connection; now: Date; canFix: boolean; ownerName: string | null }) {
  const plaid = usePlaidLink();
  const sync = useSyncConnection();
  const toast = useToast();
  const title = connectionTitle(c);
  const reauth = c.status === "needs_reauth";
  const syncing = sync.isPending;
  const id = `connection-${c.id}`;
  const onSync = () =>
    sync.mutate(c.id, {
      onSuccess: (r) => toast.show({ message: overviewSyncResult(r.added) }),
      onError: (e) => toast.show({ message: e.kind === "needs_reauth" ? ACCOUNTS_SYNC_FIX : e.readMessage }),
    });
  return (
    <Card as="article" aria-labelledby={id} className={styles.connection}>
      <div className={styles.connectionBody}>
        <span className={reauth ? styles.warningTile : styles.tile} aria-hidden="true">
          <Icon name={reauth ? "Warning" : "Accounts"} size={22} />
        </span>
        <div className={styles.connectionText}>
          <h3 id={id} className={styles.connectionTitle}>
            {title}
          </h3>
          <p className={styles.caption}>{connectionSourceText(c)}</p>
          <div className={styles.status} aria-live="polite">
            <ConnectionStatusText state={reauth ? "needs_reauth" : "connected"} compact />
            <p className={styles.caption}>{syncing ? ACCOUNTS.syncingNow : connectionDetail(c, now)}</p>
          </div>
        </div>
        <div className={styles.connectionAction}>
          {reauth && !canFix ? (
            // A family member: the owner reconnects it.
            ownerName ? <p className={styles.caption}>{FAMILY.ownerFixes(ownerName)}</p> : null
          ) : reauth ? (
            <Button
              variant="primary"
              fullWidth
              onClick={() => plaid.fix(c.id)}
              loading={isPreparing(plaid.preparing, { kind: "fix", itemId: c.id })}
              loadingText={ACCOUNTS.openingPlaid}
              aria-label={accountsFixLabel(title)}
            >
              {ACCOUNTS.fixConnection}
            </Button>
          ) : (
            <Button icon="Sync" size="small" fullWidth onClick={onSync} loading={syncing} loadingText={ACCOUNTS.syncing} aria-label={accountsSyncLabel(title)}>
              {ACCOUNTS.syncNow}
            </Button>
          )}
        </div>
      </div>
    </Card>
  );
}

/**
 * One shown account: name and balance, a credit-used bar for cards with a limit, then type and what's available (or
 * what's set aside and free to spend). One button, read as one sentence; it opens the account's settings.
 */
function BalanceRow({ model: m, onOpen }: { model: AccountBalanceDisplay; onOpen?: () => void }) {
  const warn = m.overLimit || m.freeOver;
  const detail = m.detailText === null ? null : warn ? <OverByText strong={false}>{m.detailText}</OverByText> : <span className={`${styles.detail} num`}>{m.detailText}</span>;
  const main = (
        <span className={styles.balanceMain}>
          <span className={styles.balanceTop}>
            <span className={styles.balanceTitle}>{m.title}</span>
            <span className={`${styles.amount} num ${m.balanceText === null ? styles.mutedText : ""}`}>{m.balanceText ?? ACCOUNTS.noBalance}</span>
          </span>
          {m.creditUsed !== null ? (
            <span className={styles.bar}>
              <BudgetProgressBar percent={m.creditUsed * 100} over={m.overLimit} label={accountsCreditUsedLabel(m.title)} hidden />
            </span>
          ) : null}
          {m.setAsideText !== null ? (
            <>
              <span className={styles.typeLine}>{m.typeLine}</span>
              <span className={styles.balanceBottom}>
                <span className={styles.setAside}>
                  <Icon name="Savings" size={16} className={styles.savingsIcon} />
                  <span className="num">{m.setAsideText}</span>
                </span>
                {detail}
              </span>
            </>
          ) : (
            <span className={styles.balanceBottom}>
              <span className={styles.typeLine}>{m.typeLine}</span>
              {detail}
            </span>
          )}
        </span>
  );
  // A family member can't open the settings: the same lines, read as the same one sentence, without the button.
  if (!onOpen) {
    return (
      <li className={`${styles.balanceRow} ${styles.staticRow}`}>
        <span className="visually-hidden">{m.accessibilityLabel}</span>
        <span aria-hidden="true" className={styles.staticMain}>
          {main}
        </span>
      </li>
    );
  }
  return (
    <li>
      <button type="button" className={styles.balanceRow} onClick={onOpen} aria-label={m.accessibilityLabel} aria-haspopup="dialog">
        {main}
        <Icon name="ChevronRight" size={18} className={styles.chevron} />
      </button>
    </li>
  );
}
