"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { useSession } from "@/auth/SessionProvider";
import { isLocalApiBase } from "@/config";
import { useDeleteAccount, useDevices, useMe, useSignOutDevice, useSignOutThisDevice, type Device, type Me } from "@/data/account";
import { useConnections } from "@/data/connections";
import { familyOwnerName, useCapabilities, useFamily, type Family } from "@/data/family";
import { useCategories } from "@/data/transactions";
import { deleteAccountDeletesFamilyData, deviceSubtitle, familyRole } from "@/display";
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

function Devices() {
  const devices = useDevices();
  const me = useMe();
  const signOut = useSignOutThisDevice();
  const signOutOther = useSignOutDevice();
  const toast = useToast();
  const [confirming, setConfirming] = useState(false);
  const [other, setOther] = useState<Device | null>(null);
  // The clock the subtitles are measured against: when the list arrived (a list refresh moves it).
  const now = devices.dataUpdatedAt ? new Date(devices.dataUpdatedAt) : new Date();

  return (
    <section aria-labelledby="devices-title" className={styles.section}>
      <h2 id="devices-title" className={styles.sectionTitle}>
        {ACCOUNTS.devices}
      </h2>
      {devices.data ? (
        <>
          {devices.error ? <InlineErrorBanner message={devices.error.readMessage} onRetry={() => void devices.refetch()} /> : null}
          <ListCard as="ul" aria-labelledby="devices-title">
            {devices.data.map((d) => (
              <DeviceRow key={d.id} device={d} now={now} onSignOut={d.current ? undefined : () => setOther(d)} />
            ))}
          </ListCard>
        </>
      ) : devices.error ? (
        <ErrorState message={devices.error.readMessage} onRetry={() => void devices.refetch()} retrying={devices.isFetching} headingLevel="h3" />
      ) : (
        <SkeletonList rows={2} label="Loading devices" />
      )}
      <ListCard>
        <NavigationRow title="Sign out of this device" icon="SignOut" showChevron={false} onClick={() => setConfirming(true)} />
      </ListCard>
      <ConfirmDialog
        open={confirming}
        onOpenChange={(open) => {
          if (!signOut.isPending) setConfirming(open);
        }}
        title="Sign out of this device?"
        body="Your other devices stay signed in. Your bank stays linked."
        confirmLabel="Sign out"
        onConfirm={() => signOut.mutate(me.data?.deviceId ?? null)}
        loading={signOut.isPending}
        loadingText="Signing out…"
      />
      <ConfirmDialog
        open={other !== null}
        onOpenChange={(open) => {
          if (!open) setOther(null);
        }}
        title={other ? ACCOUNTS.signOutOtherTitle(other.displayName) : ""}
        body={ACCOUNTS.signOutOtherBody}
        confirmLabel="Sign out"
        onConfirm={() => {
          const d = other;
          setOther(null);
          if (!d) return;
          // Optimistic: the row leaves at once and comes back if the server says no.
          signOutOther.mutate(d, {
            onSuccess: () => toast.show({ message: ACCOUNTS.deviceSignedOut(d.displayName) }),
            onError: (e) => toast.show({ message: e.message }),
          });
        }}
      />
    </section>
  );
}

function DeviceRow({ device, now, onSignOut }: { device: Device; now: Date; onSignOut?: () => void }) {
  const text = (
    <>
      <span className={styles.deviceName}>{device.displayName}</span>
      <span className={styles.deviceSubtitle}>{deviceSubtitle(device, now)}</span>
    </>
  );
  if (!onSignOut) return <li className={styles.device}>{text}</li>;
  return (
    <li className={styles.deviceRow}>
      <span className={styles.device}>{text}</span>
      <Button size="small" onClick={onSignOut} aria-label={ACCOUNTS.signOutDevice(device.displayName)}>
        Sign out
      </Button>
    </li>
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
