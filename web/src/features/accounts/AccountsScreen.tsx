"use client";

import { useState } from "react";
import { useDevices, useMe, useSignOutThisDevice, type Device } from "@/data/account";
import { deviceSubtitle } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { useTheme, type ThemePreference } from "@/shell/theme";
import { Card, ConfirmDialog, ErrorState, InlineErrorBanner, ListCard, NavigationRow, SegmentedControl, SkeletonList } from "@/ui";
import styles from "./AccountsScreen.module.css";

const THEMES: readonly ThemePreference[] = ["system", "light", "dark"];
const THEME_LABELS = ["System", "Light", "Dark"] as const;

/**
 * Accounts, P0 slice (PLAN §3, §10): Appearance, Signed-in devices and "Sign out of this device". Connections,
 * set aside, categories, delete account and dev tools come with P5.
 */
export function AccountsScreen() {
  return (
    <>
      <PageHeader title="Accounts" />
      <div className={styles.stack}>
        <Appearance />
        <Devices />
      </div>
    </>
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
