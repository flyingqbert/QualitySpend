/**
 * Golden parity for Signed-in devices (design/signed-in-devices/grouping.md §7): the TypeScript ports of `deviceList`,
 * `bulkSignOutDone`, `DevicePlatform.fromWire` and `DevicePolicy` equal what `:shared` produces
 * (test/golden/devices.json and display.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import { DEVICE_POLICY, DEVICES_IDLE_NOTE, bulkSignOutDone, deviceIsIdle, deviceList, devicePlatformFromWire, type DevicePlatform } from "@/display";
import devices from "./golden/devices.json";
import display from "./golden/display.json";

describe("deviceList", () => {
  it.each(devices.deviceList)("$name", (c) => {
    expect(deviceList(c.devices, c.now, c.today, c.zone)).toEqual(c.display);
  });

  it("covers unknown platforms, the 60-day boundary, the 5-minute line and a non-UTC calendar", () => {
    const names = devices.deviceList.map((c) => c.name);
    expect(names).toEqual(
      expect.arrayContaining(["unknown platforms stay single rows", "stale boundary", "active now under 5 minutes", "today and yesterday by the device's calendar"]),
    );
  });

  it("a device with no platform at all is a single row, never grouped", () => {
    const d = (id: string, platform: string | null) => ({ id, displayName: id, platform, lastActiveAt: "2026-11-28T12:00:00Z", current: false });
    const list = deviceList([d("a", null), d("b", null), d("c", " WEB "), d("d", "web")], "2026-11-28T21:00:00Z", "2026-11-28", "UTC");
    expect(list.entries.map((e) => e.kind)).toEqual(["single", "single", "group"]);
    expect(list.entries[0]).toMatchObject({ kind: "single", row: { subtitle: "Active 9 hours ago", signOutLabel: "Sign out a, active 9 hours ago" } });
  });
});

describe("bulkSignOutDone", () => {
  it.each(devices.bulkSignOutDone)("$signedOut $platform", (c) => {
    expect(bulkSignOutDone(c.signedOut, c.platform as DevicePlatform | null)).toBe(c.text);
  });
});

describe("DevicePolicy", () => {
  it("matches :shared", () => {
    expect(DEVICE_POLICY).toEqual(display.devicePolicy);
    expect(DEVICES_IDLE_NOTE).toBe("Devices unused for 60 days sign out on their own.");
  });

  it("is idle at exactly 60 days, not a second before", () => {
    const now = "2026-11-28T21:00:00Z";
    expect(deviceIsIdle("2026-09-29T21:00:00Z", now)).toBe(true);
    expect(deviceIsIdle("2026-09-29T21:00:01Z", now)).toBe(false);
  });

  it.each([
    ["web", "web"],
    [" Android ", "android"],
    ["ios", "ios"],
    ["", null],
    ["  ", null],
    ["tv", null],
    ["other", null],
    [null, null],
  ] as const)("fromWire(%j) = %j", (raw, platform) => expect(devicePlatformFromWire(raw)).toBe(platform));
});
