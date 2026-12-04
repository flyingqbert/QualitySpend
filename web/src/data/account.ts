"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { call, unwrap } from "@/api/client";
import type { components } from "@/api/schema";
import { useApi, useSession } from "@/auth/SessionProvider";

export type Me = components["schemas"]["MeResponse"];
export type Device = components["schemas"]["DeviceDto"];

/** Query keys mirror the shared repositories (PLAN §7). */
export const accountKeys = {
  me: ["me"] as const,
  devices: ["devices"] as const,
};

/** `GET /v1/me`: who's signed in; also registers this browser as a device. */
export function useMe() {
  const api = useApi();
  return useQuery({ queryKey: accountKeys.me, queryFn: ({ signal }) => unwrap(api.GET("/v1/me", { signal })) });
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
