import { ago } from "./dates";

/** The wire device (`DeviceDto`). */
export interface DeviceLike {
  platform: string;
  lastActiveAt: string;
  current: boolean;
}

/**
 * Port of `:shared` deviceSubtitle: "This device · active now", "iOS · active 3 hours ago", "Web · active now".
 * Tested against test/golden/display.json.
 */
export function deviceSubtitle(device: DeviceLike, now: string | Date): string {
  if (device.current) return "This device · active now";
  const platform = ({ android: "Android", ios: "iOS", web: "Web" } as Record<string, string>)[device.platform] ?? device.platform;
  const ms = new Date(now).getTime() - new Date(device.lastActiveAt).getTime();
  const active = Math.trunc(ms / 60_000) < 5 ? "active now" : `active ${ago(device.lastActiveAt, now)}`;
  return `${platform} · ${active}`;
}
