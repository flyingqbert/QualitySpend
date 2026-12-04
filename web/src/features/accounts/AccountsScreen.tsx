"use client";

import { useState } from "react";
import { useDevices, useMe, useSignOutThisDevice, type Device } from "@/data/account";
import { useConnections } from "@/data/connections";
import { deviceSubtitle } from "@/display";
import { isPreparing, usePlaidLink } from "@/features/plaid/PlaidLinkProvider";
import { PageHeader } from "@/shell/AppShell";
import { useTheme, type ThemePreference } from "@/shell/theme";
import { Button, Card, ConfirmDialog, ErrorState, InlineErrorBanner, ListCard, NavigationRow, SegmentedControl, SkeletonList } from "@/ui";
import { Banks } from "./Banks";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

const THEMES: readonly ThemePreference[] = ["system", "light", "dark"];
const THEME_LABELS = ["System", "Light", "Dark"] as const;

/**
 * Accounts (PLAN §3, wireframe 9): the Banks column (connections with Sync now / Fix, Plaid Link, the accounts shown in
 * QualitySpend and their settings) beside Appearance and Signed-in devices; one column below 1024px. Delete account,
 * dev tools and the shortcuts setting come with P2b.
 */
export function AccountsScreen() {
  return (
    <>
      <PageHeader title={ACCOUNTS.title} actions={<LinkAnother />} />
      <div className={styles.columns}>
        <Banks />
        <div className={styles.stack}>
          <Appearance />
          <Devices />
        </div>
      </div>
    </>
  );
}

/** "Link another account" in the header, once a bank is linked (the empty state has its own Link your bank). */
function LinkAnother() {
  const connections = useConnections();
  const plaid = usePlaidLink();
  if (!connections.data?.length) return null;
  return (
    <Button variant="primary" icon="Plus" onClick={plaid.link} loading={isPreparing(plaid.preparing, { kind: "new" })} loadingText={ACCOUNTS.openingPlaid}>
      {ACCOUNTS.linkAnother}
    </Button>
  );
}

function Appearance() {
  const { theme, setTheme } = useTheme();
  return (
    <Card as="section" title="Appearance">
      <SegmentedControl
        label="Theme"
        options={THEME_LABELS}
        selectedIndex={THEMES.indexOf(theme)}
        onSelect={(i) => setTheme(THEMES[i] ?? "system")}
      />
    </Card>
  );
}

function Devices() {
  const devices = useDevices();
  const me = useMe();
  const signOut = useSignOutThisDevice();
  const [confirming, setConfirming] = useState(false);
  // The clock the subtitles are measured against: when the list arrived (a list refresh moves it).
  const now = devices.dataUpdatedAt ? new Date(devices.dataUpdatedAt) : new Date();

  return (
    <section aria-labelledby="devices-title" className={styles.section}>
      <h2 id="devices-title" className={styles.sectionTitle}>
        Signed-in devices
      </h2>
      {devices.data ? (
        <>
          {devices.error ? <InlineErrorBanner message={devices.error.readMessage} onRetry={() => void devices.refetch()} /> : null}
          <ListCard as="ul" aria-labelledby="devices-title">
            {devices.data.map((d) => (
              <DeviceRow key={d.id} device={d} now={now} />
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
    </section>
  );
}

function DeviceRow({ device, now }: { device: Device; now: Date }) {
  return (
    <li className={styles.device}>
      <span className={styles.deviceName}>{device.displayName}</span>
      <span className={styles.deviceSubtitle}>{deviceSubtitle(device, now)}</span>
    </li>
  );
}
