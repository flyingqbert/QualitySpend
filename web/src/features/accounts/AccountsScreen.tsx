"use client";

import { useRouter } from "next/navigation";
import { useEffect, useId, useRef, useState } from "react";
import { useSession } from "@/auth/SessionProvider";
import { isLocalApiBase } from "@/config";
import { timeZone } from "@/api/device";
import { useDeleteAccount, useDevices, useMe, useSignOutDevice, useSignOutOtherDevices, useSignOutThisDevice, type Me } from "@/data/account";
import { useConnections } from "@/data/connections";
import { familyOwnerName, useCapabilities, useFamily, type Family } from "@/data/family";
import { useCategories } from "@/data/transactions";
import { localToday } from "@/data/today";
import {
  DEVICES_IDLE_NOTE,
  bulkSignOutDone,
  deleteAccountDeletesFamilyData,
  deviceList,
  familyRole,
  type BulkSignOut,
  type DevicePlatform,
  type DeviceRowDisplay,
} from "@/display";
import { familyPeopleText } from "@/features/family/FamilyScreen";
import { FAMILY } from "@/features/family/strings";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import { PageHeader } from "@/shell/AppShell";
import { useHideBalances } from "@/shell/hideBalances";
import { useTheme, type ThemePreference } from "@/shell/theme";
import {
  Button,
  Card,
  ConfirmDialog,
  ErrorState,
  InlineErrorBanner,
  LabeledSwitch,
  ListCard,
  NavigationRow,
  SegmentedControl,
  SkeletonList,
  useToast,
} from "@/ui";
import { useShortcuts } from "@/ui/shortcuts";
import { Banks } from "./Banks";
import { DevTools } from "./DevTools";
import { Section } from "./Section";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

const THEMES: readonly ThemePreference[] = ["system", "light", "dark"];
const THEME_LABELS = ["System", "Light", "Dark"] as const;

/**
 * Accounts (PLAN §3, wireframe 9): the Banks column (connections with Sync now / Fix, Plaid Link, the accounts shown in
 * QualitySpend and their settings) beside Appearance, Keyboard shortcuts, Signed-in devices and Delete account (last,
 * in its own card, like Android); one column below 1024px. Dev builds against a local API add Android's dev tools.
 */
export function AccountsScreen() {
  const { session } = useSession();
  // Inline check (not a shared constant) so production builds drop the dev tools and their strings.
  const devTools = process.env.NEXT_PUBLIC_DEV_AUTH === "1" && !!session && isLocalApiBase(session.apiBase);
  return (
    <>
      <PageHeader title={ACCOUNTS.title} actions={<LinkAnother />} />
      <div className={styles.columns}>
        <Banks />
        <div className={styles.stack}>
          <Settings />
          <Appearance />
          <Keyboard />
          <Devices />
          <DeleteAccount />
          {devTools ? <DevTools /> : null}
        </div>
      </div>
    </>
  );
}

/** "Link another account" in the header, once a bank is linked (the empty state has its own Link your bank). */
function LinkAnother() {
  const connections = useConnections();
  const plaid = usePlaidLink();
  const { capabilities } = useCapabilities();
  // A family member: the owner links banks.
  if (!connections.data?.length || !capabilities.canManageBanks) return null;
  return (
    <Button variant="primary" icon="Plus" onClick={plaid.link} loading={isPreparing(plaid.preparing, { kind: "new" })} loadingText={ACCOUNTS.openingPlaid}>
      {ACCOUNTS.linkAnother}
    </Button>
  );
}

/**
 * Android's Settings card: Hide balances (per browser, applies at once; off until hydration reads it), Family (with how
 * many people, once someone joined) and Manage categories (how many).
 */
function Settings() {
  const router = useRouter();
  const count = useCategories().data?.length;
  const people = familyPeopleText(useFamily().data);
  const [hideBalances, setHideBalances] = useHideBalances();
  return (
    <Section title={ACCOUNTS.settings}>
      <ListCard>
        <LabeledSwitch
          icon="EyeOff"
          label={ACCOUNTS.hideBalances}
          description={ACCOUNTS.hideBalancesDesc}
          checked={hideBalances === true}
          onCheckedChange={setHideBalances}
          disabled={hideBalances === null}
          className={styles.listSwitch}
        />
        <NavigationRow
          title={FAMILY.row}
          icon="People"
          trailing={people}
          href="/family/"
          onClick={(e) => {
            e.preventDefault();
            router.push("/family/");
          }}
        />
        <NavigationRow
          title={ACCOUNTS.manageCategories}
          icon="Categories"
          trailing={count === undefined ? undefined : String(count)}
          href="/categories/"
          onClick={(e) => {
            e.preventDefault();
            router.push("/categories/");
          }}
        />
      </ListCard>
    </Section>
  );
}

function Appearance() {
  const { theme, setTheme } = useTheme();
  return (
    <Section title={ACCOUNTS.appearance}>
      <Card>
        <SegmentedControl
          label="Theme"
          options={THEME_LABELS}
          selectedIndex={THEMES.indexOf(theme)}
          onSelect={(i) => setTheme(THEMES[i] ?? "system")}
        />
      </Card>
    </Section>
  );
}

/** WCAG 2.1.4: single-key shortcuts can be turned off (per browser). */
function Keyboard() {
  const [on, setOn] = useShortcuts();
  return (
    <Section title={ACCOUNTS.keyboard}>
      <Card>
        <LabeledSwitch label={ACCOUNTS.shortcuts} description={ACCOUNTS.shortcutsDesc} checked={on} onCheckedChange={setOn} />
      </Card>
    </Section>
  );
}

/** What a Sign out confirm is for: one other device, or several (a platform's or every other device). */
type SignOutTarget = { kind: "device"; id: string; name: string } | { kind: "bulk"; bulk: BulkSignOut };

/**
 * Signed-in devices (design/signed-in-devices/grouping.md §2): this device pinned first; the others newest first, 2+ on
 * one platform folded into a group (collapsed by default) whose expansion ends with "Sign out all N <platform>"; the
 * 60-day note; "Sign out all other devices" (with 2+ others) above "Sign out of this device". Every sign-out confirms,
 * then is optimistic (rows leave at once, come back on failure).
 */
export function Devices() {
  const devices = useDevices();
  const me = useMe();
  const signOut = useSignOutThisDevice();
  const signOutOther = useSignOutDevice();
  const signOutSeveral = useSignOutOtherDevices();
  const toast = useToast();
  const titleId = useId();
  const groupsId = useId();
  const heading = useRef<HTMLHeadingElement>(null);
  const [confirming, setConfirming] = useState(false);
  const [target, setTarget] = useState<SignOutTarget | null>(null);
  const [expanded, setExpanded] = useState<ReadonlySet<DevicePlatform>>(new Set());
  // The clock the subtitles are measured against: when the list arrived (a list refresh moves it).
  const now = devices.dataUpdatedAt ? new Date(devices.dataUpdatedAt) : new Date();
  const list = devices.data ? deviceList(devices.data, now, localToday(now), timeZone()) : null;

  // A group that's gone (signed out, or down to one device) leaves the open set, so it comes back collapsed.
  const groups = list?.entries.flatMap((e) => (e.kind === "group" ? [e.platform] : [])) ?? [];
  const groupsKey = groups.join(",");
  const [seenGroups, setSeenGroups] = useState(groupsKey);
  if (list && seenGroups !== groupsKey) {
    setSeenGroups(groupsKey);
    setExpanded((open) => new Set([...open].filter((p) => groups.includes(p))));
  }

  // While a sign-out runs, a focused row that leaves (signed out, or its group folded away) sends focus to the title.
  const focusCheck = useRef(false);
  useEffect(() => {
    if (!focusCheck.current) return;
    const active = document.activeElement;
    if (!active || active === document.body || !active.isConnected) heading.current?.focus();
  });

  const toggle = (platform: DevicePlatform) =>
    setExpanded((open) => {
      const next = new Set(open);
      if (!next.delete(platform)) next.add(platform);
      return next;
    });

  const confirm = () => {
    const t = target;
    setTarget(null);
    if (!t) return;
    focusCheck.current = true;
    if (t.kind === "device") {
      signOutOther.mutate(
        { id: t.id },
        {
          onSuccess: () => toast.show({ message: ACCOUNTS.deviceSignedOut(t.name) }),
          onError: (e) => toast.show({ message: e.message }),
          onSettled: () => (focusCheck.current = false),
        },
      );
    } else {
      signOutSeveral.mutate(t.bulk.platform, {
        // The server's count, not the rows removed (one may have gone meanwhile).
        onSuccess: (signedOut) => toast.show({ message: bulkSignOutDone(signedOut, t.bulk.platform) }),
        onError: (e) => toast.show({ message: e.message }),
        onSettled: () => (focusCheck.current = false),
      });
    }
  };

  const retry = () => void devices.refetch();
  return (
    <section aria-labelledby={titleId} className={styles.section}>
      <h2 id={titleId} ref={heading} tabIndex={-1} className={styles.sectionTitle}>
        {ACCOUNTS.devices}
      </h2>
      {list ? (
        <>
          {devices.error ? <InlineErrorBanner message={devices.error.readMessage} onRetry={retry} /> : null}
          <ListCard as="ul" aria-labelledby={titleId}>
            {list.current ? (
              <li>
                <DeviceRow row={list.current} />
              </li>
            ) : null}
            {list.entries.map((entry) => {
              if (entry.kind === "single") {
                const { row } = entry;
                return (
                  <li key={row.id}>
                    <DeviceRow row={row} onSignOut={() => setTarget({ kind: "device", id: row.id, name: row.name })} />
                  </li>
                );
              }
              const open = expanded.has(entry.platform);
              const id = `${groupsId}-${entry.platform}`;
              return (
                <li key={entry.platform}>
                  <NavigationRow title={entry.title} subtitle={entry.subtitle} expanded={open} controls={id} onClick={() => toggle(entry.platform)} />
                  <ul id={id} hidden={!open} aria-label={entry.title} className={styles.groupRows}>
                    {entry.rows.map((row) => (
                      <li key={row.id}>
                        <DeviceRow row={row} onSignOut={() => setTarget({ kind: "device", id: row.id, name: row.name })} />
                      </li>
                    ))}
                    <li>
                      <NavigationRow
                        title={entry.signOutAll.rowLabel}
                        icon="SignOut"
                        showChevron={false}
                        onClick={() => setTarget({ kind: "bulk", bulk: entry.signOutAll })}
                      />
                    </li>
                  </ul>
                </li>
              );
            })}
          </ListCard>
          <p className={styles.caption}>{DEVICES_IDLE_NOTE}</p>
        </>
      ) : devices.error ? (
        <ErrorState message={devices.error.readMessage} onRetry={retry} retrying={devices.isFetching} headingLevel="h3" />
      ) : (
        <SkeletonList rows={2} label={ACCOUNTS.loadingDevices} />
      )}
      <ListCard>
        {list?.signOutOthers ? (
          // Ink, like "Sign out of this device": danger is only for what can't be undone.
          <NavigationRow
            title={list.signOutOthers.rowLabel}
            icon="SignOut"
            showChevron={false}
            onClick={() => list.signOutOthers && setTarget({ kind: "bulk", bulk: list.signOutOthers })}
          />
        ) : null}
        <NavigationRow title={ACCOUNTS.signOutThis} icon="SignOut" showChevron={false} onClick={() => setConfirming(true)} />
      </ListCard>
      <ConfirmDialog
        open={confirming}
        onOpenChange={(open) => {
          if (!signOut.isPending) setConfirming(open);
        }}
        title={ACCOUNTS.signOutThisTitle}
        body={ACCOUNTS.signOutThisBody}
        confirmLabel={ACCOUNTS.signOut}
        onConfirm={() => signOut.mutate(me.data?.deviceId ?? null)}
        loading={signOut.isPending}
        loadingText={ACCOUNTS.signingOut}
      />
      <ConfirmDialog
        open={target !== null}
        onOpenChange={(open) => {
          if (!open) setTarget(null);
        }}
        title={target ? confirmTitle(target) : ""}
        body={target?.kind === "bulk" ? (target.bulk.platform === null ? ACCOUNTS.signOutOthersBody : ACCOUNTS.signOutGroupBody) : ACCOUNTS.signOutOtherBody}
        confirmLabel={ACCOUNTS.signOut}
        onConfirm={confirm}
      />
    </section>
  );
}

function confirmTitle(target: SignOutTarget): string {
  return target.kind === "device" ? ACCOUNTS.signOutOtherTitle(target.name) : target.bulk.confirmTitle;
}

/**
 * One device: name and "iOS · active 3 hours ago" read as one item, and Sign out unless it's this device. The button
 * says which device (`signOutLabel`: with its activity when names can repeat, "Sign out Chrome on Mac, active 12 days
 * ago"). With large text or little width the button wraps under the text.
 */
function DeviceRow({ row, onSignOut }: { row: DeviceRowDisplay; onSignOut?: () => void }) {
  const text = (
    <span className={styles.device}>
      <span className={styles.deviceName}>{row.name}</span>
      <span className={styles.deviceSubtitle}>{row.subtitle}</span>
    </span>
  );
  if (!onSignOut) return text;
  return (
    <div className={styles.deviceRow}>
      {text}
      <Button size="small" onClick={onSignOut} aria-label={row.signOutLabel}>
        {ACCOUNTS.signOut}
      </Button>
    </div>
  );
}

/** Last, in its own card so it isn't hit while reaching for "Sign out of this device" (Android's DeleteAccountCard). */
function DeleteAccount() {
  const remove = useDeleteAccount();
  const toast = useToast();
  const [open, setOpen] = useState(false);
  const { me } = useCapabilities();
  const family = useFamily().data;
  return (
    <Section title={ACCOUNTS.account}>
      <ListCard>
        <NavigationRow title={ACCOUNTS.deleteAccount} icon="Trash" showChevron={false} destructive onClick={() => setOpen(true)} />
      </ListCard>
      <ConfirmDialog
        open={open}
        onOpenChange={(o) => {
          if (!remove.isPending) setOpen(o);
        }}
        title={ACCOUNTS.deleteTitle}
        body={deleteBody(me, family)}
        note={ACCOUNTS.deleteAfter}
        confirmLabel={ACCOUNTS.deleteConfirm}
        destructive
        loading={remove.isPending}
        loadingText={ACCOUNTS.deleting}
        // On success this browser signs out (to Sign in, with "Your account was deleted"); only a failure stays here.
        onConfirm={() => remove.mutate(undefined, { onError: (e) => toast.show({ message: e.message }) })}
      />
    </Section>
  );
}

/**
 * What Delete account deletes: a member only their sign-in (the family's data stays with the owner); an owner with
 * members the family's data too (`Family.deleteAccountDeletesFamilyData`); else everything of theirs.
 */
export function deleteBody(me: Me | undefined, family: Family | undefined): string {
  if (me && familyRole(me.role) === "member") {
    const owner = familyOwnerName(me, family);
    return owner ? FAMILY.deleteBodyMember(owner) : FAMILY.deleteBodyMemberGeneric;
  }
  if (family && deleteAccountDeletesFamilyData(family)) return FAMILY.deleteBodyOwner;
  return ACCOUNTS.deleteBody;
}
