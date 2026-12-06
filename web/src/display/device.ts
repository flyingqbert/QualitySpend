import { ago, count } from "./dates";

/** The wire device (`DeviceDto`). */
export interface DeviceLike {
  platform: string | null;
  lastActiveAt: string;
  current: boolean;
}

/** A device as Signed-in devices lists it. */
export interface DeviceListItem extends DeviceLike {
  id: string;
  displayName: string;
}

/**
 * Port of `:shared` DevicePolicy (shared/.../core/DevicePolicy.kt): a device idle `IDLE_DAYS`+ days is signed out
 * (boundary: exactly 60 days idle is expired, as on the server); one seen within `ACTIVE_NOW_MINUTES` reads "active now".
 * Checked against test/golden/display.json `devicePolicy`.
 */
export const DEVICE_POLICY = { idleDays: 60, activeNowMinutes: 5 } as const;

const DAY_MS = 86_400_000;
const ACTIVE_NOW_MS = DEVICE_POLICY.activeNowMinutes * 60_000;
const ms = (t: string | Date) => new Date(t).getTime();

/** `DevicePolicy.isIdle`: `now - lastActiveAt >= IDLE_DAYS`. */
export function deviceIsIdle(lastActiveAt: string | Date, now: string | Date): boolean {
  return ms(now) - ms(lastActiveAt) >= DEVICE_POLICY.idleDays * DAY_MS;
}

/** The platforms that group (`DevicePlatform`, locked to the server's `ClientPlatform` minus Other). */
export type DevicePlatform = "web" | "android" | "ios";
const PLATFORMS: readonly DevicePlatform[] = ["ios", "android", "web"];

/** `DevicePlatform.fromWire`: null for null, blank or a value this build doesn't know. */
export function devicePlatformFromWire(raw: string | null | undefined): DevicePlatform | null {
  const v = raw?.trim().toLowerCase();
  if (!v) return null;
  return PLATFORMS.find((p) => p === v) ?? null;
}

/** "Web", "Android", "iOS". */
export function platformTitle(platform: DevicePlatform): string {
  return platform === "web" ? "Web" : platform === "android" ? "Android" : "iOS";
}

/**
 * Port of `:shared` deviceSubtitle: "This device · active now", "iOS · active 3 hours ago", "Web · active now".
 * Tested against test/golden/display.json.
 */
export function deviceSubtitle(device: DeviceLike, now: string | Date): string {
  if (device.current) return "This device · active now";
  const platform = ({ android: "Android", ios: "iOS", web: "Web" } as Record<string, string>)[device.platform ?? ""] ?? device.platform;
  return `${platform} · ${rowActivity(device.lastActiveAt, now)}`;
}

/** One device row (`DeviceRowDisplay`). `signOutLabel` names the Sign out button (with the activity when names can repeat). */
export interface DeviceRowDisplay {
  id: string;
  name: string;
  subtitle: string;
  signOutLabel: string;
}

/** "Sign out several" (`BulkSignOut`): `platform` null is every other device. */
export interface BulkSignOut {
  platform: DevicePlatform | null;
  count: number;
  rowLabel: string;
  confirmTitle: string;
}

export type DeviceEntry =
  | { kind: "single"; row: DeviceRowDisplay }
  | { kind: "group"; platform: DevicePlatform; title: string; subtitle: string; rows: DeviceRowDisplay[]; signOutAll: BulkSignOut };

/** `DeviceListDisplay`: see `deviceList`. */
export interface DeviceListDisplay {
  current: DeviceRowDisplay | null;
  entries: DeviceEntry[];
  total: number;
  othersCount: number;
  signOutOthers: BulkSignOut | null;
}

/**
 * Port of `:shared` deviceList (shared/.../display/DeviceList.kt, design/signed-in-devices/grouping.md §2): this device
 * pinned (`current`); the others newest first as `entries`, where 2+ devices on a known platform form a group and
 * everything else (a lone device, or a null / blank / unknown platform) is a single row; devices idle 60+ days (except
 * this one) dropped. `today` (YYYY-MM-DD) and `zone` (IANA) decide a group's "last active today / yesterday".
 * Tested against test/golden/devices.json.
 */
export function deviceList(devices: readonly DeviceListItem[], now: string | Date, today: string, zone: string): DeviceListDisplay {
  const currentDevice = devices.find((d) => d.current) ?? null;
  const others = devices
    .filter((d) => !d.current && !deviceIsIdle(d.lastActiveAt, now))
    .sort((a, b) => ms(b.lastActiveAt) - ms(a.lastActiveAt) || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));

  const known = new Map<DevicePlatform, DeviceListItem[]>();
  for (const d of others) {
    const p = devicePlatformFromWire(d.platform);
    if (p) known.set(p, [...(known.get(p) ?? []), d]);
  }
  const unsorted: { at: number; entry: DeviceEntry }[] = [];
  for (const d of others) {
    if (!devicePlatformFromWire(d.platform)) unsorted.push({ at: ms(d.lastActiveAt), entry: { kind: "single", row: inGroupRow(d, now) } });
  }
  for (const [platform, list] of known) {
    const first = list[0]!;
    if (list.length === 1) {
      unsorted.push({ at: ms(first.lastActiveAt), entry: { kind: "single", row: knownSingleRow(first, now) } });
      continue;
    }
    const n = list.length;
    unsorted.push({
      at: ms(first.lastActiveAt),
      entry: {
        kind: "group",
        platform,
        title: platformTitle(platform),
        subtitle: `${countNoun(platform, n)} · ${groupActivity(first.lastActiveAt, now, today, zone)}`,
        rows: list.map((d) => inGroupRow(d, now)),
        signOutAll: {
          platform,
          count: n,
          rowLabel: `Sign out all ${platformCountNoun(platform, n)}`,
          confirmTitle: `Sign out ${platformCountNoun(platform, n)}?`,
        },
      },
    });
  }
  // Stable, as Kotlin's sortedByDescending: ties keep unknown singles first, then platforms in first-seen order.
  const entries = unsorted.sort((a, b) => b.at - a.at).map((e) => e.entry);

  const othersCount = others.length;
  return {
    current: currentDevice
      ? { id: currentDevice.id, name: currentDevice.displayName, subtitle: "This device · active now", signOutLabel: `Sign out ${currentDevice.displayName}` }
      : null,
    entries,
    total: othersCount + (currentDevice ? 1 : 0),
    othersCount,
    signOutOthers:
      othersCount >= 2
        ? { platform: null, count: othersCount, rowLabel: "Sign out all other devices", confirmTitle: `Sign out ${othersCount} other devices?` }
        : null,
  };
}

/**
 * The toast after a bulk sign-out, from the server's count (not the rows removed): "2 browsers signed out.",
 * "2 Android devices signed out.", "7 devices signed out."; 0: "Those devices were already signed out."
 */
export function bulkSignOutDone(signedOut: number, platform: DevicePlatform | null): string {
  if (signedOut <= 0) return "Those devices were already signed out.";
  if (platform === null) return `${count(signedOut, "device")} signed out.`;
  return `${platformCountNoun(platform, signedOut)} signed out.`;
}

/** The note under the list: "Devices unused for 60 days sign out on their own." */
export const DEVICES_IDLE_NOTE = `Devices unused for ${DEVICE_POLICY.idleDays} days sign out on their own.`;

/** "4 browsers" (Web), "2 devices" (Android, iOS): a group's subtitle, where the title names the platform. */
function countNoun(platform: DevicePlatform, n: number): string {
  return platform === "web" ? count(n, "browser") : count(n, "device");
}

/** "4 browsers", "2 Android devices", "1 iOS device": stands alone, so it names the platform. */
function platformCountNoun(platform: DevicePlatform, n: number): string {
  return platform === "web" ? count(n, "browser") : `${n} ${platformTitle(platform)} ${n === 1 ? "device" : "devices"}`;
}

/** "active now", "active 3 hours ago", "active yesterday", "active 12 days ago". */
function rowActivity(lastActiveAt: string, now: string | Date): string {
  return ms(now) - ms(lastActiveAt) < ACTIVE_NOW_MS ? "active now" : `active ${ago(lastActiveAt, now)}`;
}

/** A group's newest activity by calendar day in `zone`: "active now", "last active today / yesterday / 12 days ago". */
function groupActivity(newest: string, now: string | Date, today: string, zone: string): string {
  if (ms(now) - ms(newest) < ACTIVE_NOW_MS) return "active now";
  const days = Math.round((Date.parse(`${today}T00:00:00Z`) - Date.parse(`${localDate(newest, zone)}T00:00:00Z`)) / DAY_MS);
  if (days <= 0) return "last active today";
  if (days === 1) return "last active yesterday";
  return `last active ${days} days ago`;
}

/** The calendar date (YYYY-MM-DD) of an instant in an IANA zone. */
function localDate(instant: string, zone: string): string {
  const parts = new Intl.DateTimeFormat("en-US", { timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(new Date(instant));
  const part = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${part("year")}-${part("month")}-${part("day")}`;
}

function inGroupRow(d: DeviceListItem, now: string | Date): DeviceRowDisplay {
  const activity = rowActivity(d.lastActiveAt, now);
  return { id: d.id, name: d.displayName, subtitle: activity.charAt(0).toUpperCase() + activity.slice(1), signOutLabel: `Sign out ${d.displayName}, ${activity}` };
}

function knownSingleRow(d: DeviceListItem, now: string | Date): DeviceRowDisplay {
  return { id: d.id, name: d.displayName, subtitle: deviceSubtitle(d, now), signOutLabel: `Sign out ${d.displayName}` };
}
