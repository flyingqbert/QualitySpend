"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { call, unwrap } from "@/api/client";
import { fromCode } from "@/api/errors";
import type { components } from "@/api/schema";
import { useApi, useSession } from "@/auth/SessionProvider";
import { devicePlatformFromWire, type DevicePlatform } from "@/display";
import { withPendingGuides } from "./guides";
import { withSeenGuides } from "./seenGuides";

export type Me = components["schemas"]["MeResponse"];
export type Device = components["schemas"]["DeviceDto"];

/** Query keys mirror the shared repositories (PLAN §7). */
export const accountKeys = {
  me: ["me"] as const,
  devices: ["devices"] as const,
};

/**
 * `GET /v1/me`: who's signed in; also registers this browser as a device. Walkthroughs seen in this session or still
 * pending on this browser are in `seenGuides`, and the pending ones are sent again (`guides.ts`).
 */
export function useMe() {
  const api = useApi();
  const qc = useQueryClient();
  return useQuery({
    queryKey: accountKeys.me,
    queryFn: async ({ signal }) => withPendingGuides(api, qc, withSeenGuides(qc, await unwrap(api.GET("/v1/me", { signal })))),
  });
}

/** Signed-in devices, this one first, then most recently active (as Android). */
export function useDevices() {
  const api = useApi();
  return useQuery({
    queryKey: accountKeys.devices,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/devices", { signal })),
    select: sortDevices,
  });
}

export function sortDevices(devices: Device[]): Device[] {
  return [...devices].sort((a, b) => Number(b.current) - Number(a.current) || b.lastActiveAt.localeCompare(a.lastActiveAt));
}

/**
 * "Sign out of this device": revoke this device's session on the server, then sign out here. Best effort like
 * Android: offline still signs out locally.
 */
export function useSignOutThisDevice() {
  const api = useApi();
  const { endSession } = useSession();
  return useMutation({
    mutationFn: async (deviceId: string | null) => {
      if (deviceId) await call(api.DELETE("/v1/devices/{id}", { params: { path: { id: deviceId } } }));
    },
    onSettled: () => endSession(null),
  });
}

/**
 * Sign another device out (`DELETE /v1/devices/{id}`): it leaves the list at once and comes back if the server says no.
 * A device already gone (404) counts as done, as Android's repository. On success the list is refreshed from the server.
 */
export function useSignOutDevice() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async (device: { id: string }) => {
      const r = await call(api.DELETE("/v1/devices/{id}", { params: { path: { id: device.id } } }));
      if (!r.ok && r.error.kind !== "not_found") throw r.error;
    },
    onMutate: async (device) => {
      await qc.cancelQueries({ queryKey: accountKeys.devices });
      const previous = qc.getQueryData<Device[]>(accountKeys.devices);
      qc.setQueryData<Device[]>(accountKeys.devices, (list) => list?.filter((d) => d.id !== device.id));
      return { previous };
    },
    onError: (_e, _device, context) => {
      if (context?.previous) qc.setQueryData(accountKeys.devices, context.previous);
    },
    onSuccess: () => void qc.invalidateQueries({ queryKey: accountKeys.devices }),
  });
}

/**
 * "Sign out all N <platform>" (`POST /v1/devices/sign-out-others`). `platform` null (no UI uses it now) sends
 * no body (every other device, as an older server expects); a platform sends `{platform}`. Optimistic: the matching rows
 * (never this device) leave at once; a failure restores the exact list from before. Resolves to the server's
 * `signedOut` (which can be lower than the rows removed), then refreshes the list.
 */
export function useSignOutOtherDevices() {
  const api = useApi();
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async (platform: DevicePlatform | null): Promise<number> => {
      const r = await call(
        platform === null ? api.POST("/v1/devices/sign-out-others") : api.POST("/v1/devices/sign-out-others", { body: { platform } }),
      );
      if (!r.ok) throw r.error;
      return r.value.signedOut;
    },
    onMutate: async (platform) => {
      await qc.cancelQueries({ queryKey: accountKeys.devices });
      const previous = qc.getQueryData<Device[]>(accountKeys.devices);
      qc.setQueryData<Device[]>(accountKeys.devices, (list) =>
        list?.filter((d) => d.current || (platform !== null && devicePlatformFromWire(d.platform) !== platform)),
      );
      return { previous };
    },
    onError: (_e, _platform, context) => {
      if (context?.previous) qc.setQueryData(accountKeys.devices, context.previous);
    },
    onSuccess: () => void qc.invalidateQueries({ queryKey: accountKeys.devices }),
  });
}

/**
 * Delete account (`DELETE /v1/me`): the server unlinks every bank at Plaid and deletes everything; then the identity
 * user goes (best effort) and this browser signs out with Android's "Your account was deleted" notice. A failure
 * leaves everything as it was (the caller shows `.message`).
 */
export function useDeleteAccount() {
  const api = useApi();
  const { identity, endSession } = useSession();
  return useMutation({
    mutationFn: async () => {
      const r = await call(api.DELETE("/v1/me"));
      if (!r.ok) throw r.error;
    },
    onSuccess: async () => {
      await identity?.deleteUser().catch(() => undefined);
      endSession(fromCode(401, "account_deleted", null));
    },
  });
}
