"use client";

import { useState } from "react";
import { useIsMutating } from "@tanstack/react-query";
import { SYNC_CONNECTION_KEY, sortConnections, useConnections, useSyncConnection, type Account, type Connection } from "@/data/connections";
import { SYNC_ALL_KEY, useSyncAll } from "@/data/overview";
import { familyOwnerName, useCapabilities, useFamily } from "@/data/family";
import {
  ACCOUNTS_SYNC_ALL,
  ACCOUNTS_SYNC_ALL_LOADING,
  ACCOUNTS_SYNC_FIX,
  accountGroups,
  accountsActiveSummary,
  accountsCreditUsedLabel,
  accountsFixLabel,
  accountsManageLabel,
  accountsSyncLabel,
  balanceDisplay,
  bankLogo,
  banksSummary,
  connectionDetail,
  connectionSourceText,
  connectionTitle,
  overviewSyncOutcome,
  overviewSyncResult,
  type AccountBalanceDisplay,
  type BanksSummary,
} from "@/display";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import {
  BankLogoTile,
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
  ListCard,
  NavigationRow,
  OverByText,
  PeekButton,
  SkeletonList,
  useToast,
} from "@/ui";
import { FAMILY } from "@/features/family/strings";
import { useAmountPeek, useHideBalances } from "@/shell/hideBalances";
import { AccountSettingsSheet, ManageAccountsSheet } from "./AccountSheets";
import { isPlan529 } from "./Plan529Section";
import { BanksStatusLine, OwnerFixesNote, SyncRow } from "./BanksParts";
import { useLargeText } from "@/ui/components/useSize";
import { useCollapsedGroups } from "./collapsedGroups";
import { useBanksExpanded } from "./expandedBanks";
import { Section } from "./Section";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

/** Accounts shown in QualitySpend across every connection (the last one can't be turned off). */
export const shownCount = (list: readonly Connection[]): number => list.reduce((n, c) => n + c.accounts.filter((a) => a.shown).length, 0);

/**
 * The Banks column (Android `AccountsScreen` top half): re-auth cards first, then the rest (2+ banks: one summary card
 * that opens to them, `BanksCard`); "Accounts in QualitySpend"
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
  const ownerName = familyOwnerName(me, useFamily().data);
  const owner = ownerName ?? FAMILY.ownerFallback;
  // Hide balances: rows and the settings breakdown are peek groups of this screen (one at a time).
  const [hideBalances] = useHideBalances();
  const peek = useAmountPeek<string>(hideBalances);
  // Which account groups this browser keeps closed (every group starts open).
  const [collapsed, toggleGroup] = useCollapsedGroups();
  // 2+ banks: one summary card; "syncing…" while any bank's Sync now (or Sync all banks) runs.
  const syncing = useIsMutating({ mutationKey: SYNC_CONNECTION_KEY }) + useIsMutating({ mutationKey: SYNC_ALL_KEY }) > 0;
  const summary = list ? banksSummary(list, caps.canManageBanks, syncing, now) : null;

  let body;
  if (!list) {
    body = (
      <Section title={ACCOUNTS.banks}>
        {connections.error ? (
          <ErrorState message={connections.error.readMessage} onRetry={retry} retrying={connections.isFetching} headingLevel="h3" />
        ) : (
          <SkeletonList rows={3} label={ACCOUNTS.loading} />
        )}
      </Section>
    );
  } else if (list.length === 0) {
    body = (
      <Section title={ACCOUNTS.banks}>
        {connections.error ? <InlineErrorBanner message={connections.error.readMessage} onRetry={retry} /> : null}
        {caps.canManageBanks ? (
          <LinkBankCard onLink={plaid.link} preparing={isPreparing(plaid.preparing, { kind: "new" })} />
        ) : member ? (
          <EmptyState title={FAMILY.noBankTitle} body={FAMILY.noBankBody(owner)} icon="Bank" />
        ) : (
          <SkeletonList rows={1} label={ACCOUNTS.loading} />
        )}
      </Section>
    );
  } else {
    const accounts = list.flatMap((c) => c.accounts);
    const shown = shownCount(list);
    const shownAccounts = accounts.filter((a) => a.shown);
    // Cards and loans, checking and savings, 529 plans, other: null (no headings) when they're all one kind.
    const groups = accountGroups(shownAccounts, (a) => a);
    const row = (a: Account) => {
      const group = rowGroup(a.id);
      return (
        <BalanceRow
          key={a.id}
          model={balanceDisplay(a, peek.visibility(group))}
          // A family member opens only 529 rows (their projection, read-only).
          onOpen={caps.canEditAccountSettings || (member && isPlan529(a)) ? () => setSettingsFor(a.id) : undefined}
          peek={peek.masked ? { peeking: peek.peeking === group, onToggle: () => peek.toggle(group) } : undefined}
        />
      );
    };
    body = (
      <>
        {connections.error ? <InlineErrorBanner message={connections.error.readMessage} onRetry={retry} /> : null}
        <Section title={ACCOUNTS.banks}>
          {summary ? (
            <BanksCard list={list} summary={summary} now={now} ownerName={member ? owner : null} />
          ) : (
            list.map((c) => <ConnectionCard key={c.id} connection={c} now={now} canFix={caps.canManageBanks} ownerName={member ? owner : null} />)
          )}
        </Section>
        <Section title={ACCOUNTS.inApp} description={accountsActiveSummary(shown, accounts.length)}>
          {/* A card per group (its header is the card's top row), or one card when they're all one kind; then Manage. */}
          <div className={styles.groups}>
            {groups ? (
              groups.map((g) => {
                const open = !collapsed.has(g.key);
                const listId = `account-group-${g.key}`;
                return (
                  <ListCard key={g.key}>
                    <NavigationRow title={g.title} trailing={g.countText} expanded={open} controls={listId} heading={3} onClick={() => toggleGroup(g.key)} />
                    <ul id={listId} hidden={!open} aria-label={g.title} className={styles.balanceList}>
                      {g.items.map(row)}
                    </ul>
                  </ListCard>
                );
              })
            ) : shownAccounts.length > 0 ? (
              <ListCard as="ul" className={styles.balanceList}>
                {shownAccounts.map(row)}
              </ListCard>
            ) : null}
            {/* A family member: the owner picks which accounts show and sets them up. */}
            {caps.canEditAccountSettings ? (
              <Button fullWidth onClick={() => setManageOpen(true)} aria-label={accountsManageLabel(shown, accounts.length)}>
                {ACCOUNTS.manage}
              </Button>
            ) : null}
          </div>
        </Section>
        {member ? (
          <InfoNote icon="People">{FAMILY.ownerManagesBanks(owner)}</InfoNote>
        ) : caps.canManageBanks ? (
          <InfoNote icon="Devices">{ACCOUNTS.linkNote}</InfoNote>
        ) : null}
        {caps.canEditAccountSettings ? (
          <>
            <ManageAccountsSheet open={manageOpen} onOpenChange={setManageOpen} connections={list} />
            <AccountSettingsSheet account={findAccount(list, settingsFor)} onClose={() => setSettingsFor(null)} shownCount={shown} peek={peek} />
          </>
        ) : member ? (
          <AccountSettingsSheet
            account={memberAccount(list, settingsFor)}
            onClose={() => setSettingsFor(null)}
            shownCount={shown}
            peek={peek}
            editable={false}
            ownerName={ownerName}
          />
        ) : null}
      </>
    );
  }
  return <div className={styles.stack}>{body}</div>;
}

/** The peek group of an account's row. */
const rowGroup = (accountId: string) => `account:${accountId}`;

const findAccount = (list: readonly Connection[], id: string | null): Account | null =>
  id === null ? null : (list.flatMap((c) => c.accounts).find((a) => a.id === id) ?? null);

/** A member's open account: only ever a 529. */
const memberAccount = (list: readonly Connection[], id: string | null): Account | null => {
  const a = findAccount(list, id);
  return a && isPlan529(a) ? a : null;
};

/**
 * Banks with 2+ connections: one card. Its header (the shared `banksSummary`: bank tile, "3 banks connected", status
 * line; no Sync now) opens in place to every bank's `ConnectionCardContent` (open or closed is remembered per browser);
 * collapsed, the banks needing re-auth stay pinned under it, each with its own Fix (a member: none, and the owner-fixes
 * note once). Closed, the bodies stay mounted but `hidden`, so `aria-controls` always resolves.
 */
function BanksCard({ list, summary, now, ownerName }: { list: readonly Connection[]; summary: BanksSummary; now: Date; ownerName: string | null }) {
  const plaid = usePlaidLink();
  const syncAll = useSyncAll();
  const toast = useToast();
  // Sync all banks: the same run as Overview's Sync now (every Connected bank in turn), worded by `overviewSyncOutcome`.
  const onSyncAll = () =>
    syncAll.mutate(undefined, {
      onSuccess: (o) => toast.show({ message: overviewSyncOutcome(o) }),
      onError: (e) => toast.show({ message: e.readMessage }),
    });
  const [expanded, toggle] = useBanksExpanded("accounts");
  const listId = "banks-list-accounts";
  const attention = summary.tone === "attention";
  return (
    <ListCard className={styles.banksCard}>
      <div>
        <NavigationRow
          title={summary.title}
          leading={
            <span className={attention ? styles.warningTile : styles.tile}>
              <Icon name={attention ? "Warning" : "Accounts"} size={22} />
            </span>
          }
          supporting={<BanksStatusLine summary={summary} compact={false} />}
          accessibilityLabel={summary.accessibilityLabel}
          expanded={expanded}
          controls={listId}
          onClick={toggle}
          className={styles.banksHeader}
        />
        {/* The detail ("syncing…", "synced 2 min ago") as a polite live region, outside the button's name. */}
        <span className="visually-hidden" aria-live="polite">
          {summary.detail ?? ""}
        </span>
      </div>
      {/* Under the header, collapsed or expanded, while any bank is Connected; each bank keeps its own Sync now. */}
      {summary.showSyncAll ? (
        <div className={styles.syncAll}>
          <Button icon="Sync" fullWidth onClick={onSyncAll} loading={syncAll.isPending} loadingText={ACCOUNTS_SYNC_ALL_LOADING}>
            {ACCOUNTS_SYNC_ALL}
          </Button>
        </div>
      ) : null}
      <div id={listId} hidden={!expanded} className={styles.bankBodies}>
        {list.map((c) => (
          <ConnectionCardContent key={c.id} connection={c} now={now} canFix={summary.showFix} ownerName={ownerName} />
        ))}
      </div>
      {!expanded && summary.pinned.length > 0 ? (
        <ul className={styles.pinnedRows} aria-label={summary.status}>
          {summary.pinned.map((b) => (
            <SyncRow
              key={b.id}
              title={b.title}
              reauth
              detail={null}
              fixing={isPreparing(plaid.preparing, { kind: "fix", itemId: b.id })}
              onFix={summary.showFix ? () => plaid.fix(b.id) : undefined}
              fixLabel={b.fixLabel}
              pinned
              showSyncPaused
              logo={b.logo}
            />
          ))}
        </ul>
      ) : null}
      {!expanded && summary.ownerNoteCount > 0 && ownerName ? <OwnerFixesNote count={summary.ownerNoteCount} ownerName={ownerName} /> : null}
    </ListCard>
  );
}

/** One linked bank in its own card (0 or 1 bank). */
/** [ownerName]: a family member's owner (who reconnects it); null while `/me` loads (nothing owner-only shows). */
function ConnectionCard(props: { connection: Connection; now: Date; canFix: boolean; ownerName: string | null }) {
  return <ConnectionCardContent {...props} card />;
}

/**
 * One linked bank: what it is, whether it syncs, and its one action (Sync now, or Fix when it needs re-auth). [card]:
 * in its own card; otherwise a flush body inside the banks summary.
 */
function ConnectionCardContent({
  connection: c,
  now,
  canFix,
  ownerName,
  card = false,
}: {
  connection: Connection;
  now: Date;
  canFix: boolean;
  ownerName: string | null;
  card?: boolean;
}) {
  const plaid = usePlaidLink();
  const sync = useSyncConnection();
  const toast = useToast();
  const title = connectionTitle(c);
  const reauth = c.status === "needs_reauth";
  const syncing = sync.isPending;
  const id = `connection-${c.id}`;
  const onSync = () =>
    sync.mutate(c.id, {
      onSuccess: (r) => toast.show({ message: overviewSyncResult(r.added, r.refreshing ?? false) }),
      onError: (e) => toast.show({ message: e.kind === "needs_reauth" ? ACCOUNTS_SYNC_FIX : e.readMessage }),
    });
  const body = (
    <div className={styles.connectionBody}>
      {reauth ? (
        // Re-auth keeps the warning tile (the approved signal on this card), never the logo.
        <span className={styles.warningTile} aria-hidden="true">
          <Icon name="Warning" size={22} />
        </span>
      ) : (
        <BankLogoTile
          logo={bankLogo(c)}
          size="card"
          fallback={
            <span className={styles.tile}>
              <Icon name="Accounts" size={22} />
            </span>
          }
        />
      )}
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
  );
  return card ? (
    <Card as="article" aria-labelledby={id} className={styles.connection}>
      {body}
    </Card>
  ) : (
    <article aria-labelledby={id} className={`${styles.connection} ${styles.bankBody}`}>
      {body}
    </article>
  );
}

/**
 * One shown account: name and balance, a credit-used bar for cards with a limit, then type and what's available (or
 * what's set aside and free to spend). One button, read as one sentence; it opens the account's settings. With Hide
 * balances on, [peek] adds the Eye before the chevron: its own button (a sibling, so it never opens the settings), and
 * a peek announces the row's real sentence once.
 */
function BalanceRow({ model: m, onOpen, peek }: { model: AccountBalanceDisplay; onOpen?: () => void; peek?: { peeking: boolean; onToggle: () => void } }) {
  const eye = peek ? (
    <>
      <PeekButton
        peeking={peek.peeking}
        onClick={peek.onToggle}
        showLabel={ACCOUNTS.showBalanceFor(m.title)}
        hideLabel={ACCOUNTS.hideBalanceFor(m.title)}
        className={styles.rowEye}
      />
      <span className="visually-hidden" aria-live="polite">
        {peek.peeking ? m.accessibilityLabel : ""}
      </span>
    </>
  ) : null;
  const warn = m.overLimit || m.freeOver;
  // Large text: the name goes above the amount (whole, wrapping) instead of being cut short, as on Android.
  const { probeRef, large } = useLargeText();
  const detail = m.detailText === null ? null : warn ? <OverByText strong={false}>{m.detailText}</OverByText> : <span className={`${styles.detail} num`}>{m.detailText}</span>;
  const main = (
        <span className={styles.balanceMain}>
          <span ref={probeRef} className={styles.remProbe} aria-hidden="true" />
          <span className={`${styles.balanceTop} ${large ? styles.balanceTopStacked : ""}`}>
            <span className={styles.balanceTitle} title={m.title}>
              {m.title}
            </span>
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
      <li className={`${styles.balanceRow} ${styles.staticRow} ${peek ? styles.peekRow : ""}`}>
        <span className="visually-hidden">{m.accessibilityLabel}</span>
        <span aria-hidden="true" className={styles.staticMain}>
          {main}
        </span>
        {peek ? <span className={styles.eyeSpace} aria-hidden="true" /> : null}
        {eye}
      </li>
    );
  }
  return (
    <li className={peek ? styles.peekRow : undefined}>
      <button type="button" className={styles.balanceRow} onClick={onOpen} aria-label={m.accessibilityLabel} aria-haspopup="dialog">
        {main}
        {peek ? <span className={styles.eyeSpace} /> : null}
        <Icon name="ChevronRight" size={18} className={styles.chevron} />
      </button>
      {eye}
    </li>
  );
}
