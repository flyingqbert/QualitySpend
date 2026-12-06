import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import createClient from "openapi-fetch";
import { createElement, type ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import familyFixture from "../../test/fixtures/family.json";
import memberFixture from "../../test/fixtures/family-member.json";
import inviteFixture from "../../test/fixtures/family-invite.json";
import meFixture from "../../test/fixtures/me.json";
import meMemberFixture from "../../test/fixtures/me-member.json";
import type { Api, ApiPaths } from "@/api/client";
import { accountKeys, useMe, type Me } from "./account";
import {
  familyKeys,
  familyOwnerName,
  swapDataSet,
  useCapabilities,
  useCreateInvite,
  useFamily,
  useJoinFamily,
  useLeaveFamily,
  useRemoveMember,
  useWithdrawInvite,
  withInvite,
  type CreatedInvite,
  type Family,
} from "./family";

/**
 * The family data layer (shared `FamilyRepository`) against the typed client over a scripted fetch: an invite is listed
 * once made (replacing the same email's), withdraw and remove are optimistic and go back in place (not for
 * `not_found`), a malformed code never reaches the server, and join/leave drop every cache and reload `/me`.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;
const BOOM: Reply = { status: 500, body: { code: "internal", message: "Boom", field: null } };

const owner = familyFixture as unknown as Family;
const member = memberFixture as unknown as Family;
const created = inviteFixture as unknown as CreatedInvite;

function setup(script: Script = () => undefined) {
  const requests: { method: string; path: string; body: unknown }[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      requests.push({ method: req.method, path, body });
      const reply = (await script(req.method, path, body)) ?? { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  qc.setQueryData(familyKeys.family, structuredClone(owner));
  const wrapper = ({ children }: { children: ReactNode }) => createElement(QueryClientProvider, { client: qc }, children);
  const family = () => qc.getQueryData<Family>(familyKeys.family)!;
  return { qc, requests, wrapper, family };
}

describe("withInvite and the owner's name", () => {
  it("lists a new invite, replacing a pending one for the same email (any case)", () => {
    const again = { ...created, id: "invite-again", email: "SAM@example.com" };
    expect(withInvite(owner, again).invites.map((i) => i.id)).toEqual(["invite-again"]);
    expect(withInvite(owner, created).invites.map((i) => i.email)).toEqual(["sam@example.com", "alex@example.com"]);
  });
  it("a member's owner comes from /me, else the family; an owner has none", () => {
    expect(familyOwnerName(meMemberFixture as Me, undefined)).toBe("Matt");
    expect(familyOwnerName({ ...(meMemberFixture as Me), familyOwnerName: null }, member)).toBe("Matt");
    expect(familyOwnerName({ ...(meMemberFixture as Me), familyOwnerName: null }, undefined)).toBeNull();
    expect(familyOwnerName(meFixture as Me, owner)).toBeNull();
  });
});

describe("invite, withdraw, remove", () => {
  it("invite: not optimistic; the server's invite is listed on success", async () => {
    let answer!: (r: Reply) => void;
    const { wrapper, family, requests } = setup((m, p) => (m === "POST" && p === "/v1/family/invites" ? new Promise<Reply>((r) => (answer = r)) : undefined));
    const { result } = renderHook(() => useCreateInvite(), { wrapper });
    act(() => result.current.mutate(" alex@example.com "));
    await waitFor(() => expect(requests).toHaveLength(1));
    expect(requests[0]!.body).toEqual({ email: "alex@example.com" });
    expect(family().invites).toHaveLength(1);
    answer({ status: 201, body: created });
    await waitFor(() => expect(family().invites.map((i) => i.id)).toEqual(["invite-sam", "invite-new"]));
  });

  it("invite: already_member is the save error, nothing listed", async () => {
    const { wrapper, family } = setup(() => ({ status: 409, body: { code: "already_member", message: "Kelly is already in your family.", field: null } }));
    const { result } = renderHook(() => useCreateInvite(), { wrapper });
    act(() => result.current.mutate("kelly@example.com"));
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(result.current.error).toMatchObject({ kind: "already_member", message: "Kelly is already in your family." });
    expect(family().invites).toHaveLength(1);
  });

  it("withdraw: leaves at once, comes back in place when the server says no", async () => {
    let answer!: (r: Reply) => void;
    const { wrapper, family } = setup(() => new Promise<Reply>((r) => (answer = r)));
    const { result } = renderHook(() => useWithdrawInvite(), { wrapper });
    act(() => result.current.mutate(owner.invites[0]!));
    await waitFor(() => expect(family().invites).toEqual([]));
    answer(BOOM);
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(family().invites).toEqual(owner.invites);
  });

  it("remove: a not_found answer means it's already gone (success, not put back)", async () => {
    const { wrapper, family, requests } = setup(() => ({ status: 404, body: { code: "not_found", message: "Not found", field: null } }));
    const { result } = renderHook(() => useRemoveMember(), { wrapper });
    act(() => result.current.mutate(owner.members[0]!));
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(requests[0]).toMatchObject({ method: "DELETE", path: "/v1/family/members/user-kelly" });
    expect(family().members).toEqual([]);
  });

  it("remove: owner_only puts the member back", async () => {
    const { wrapper, family } = setup(() => ({ status: 403, body: { code: "owner_only", message: "Only the family's owner can remove people.", field: null } }));
    const { result } = renderHook(() => useRemoveMember(), { wrapper });
    act(() => result.current.mutate(owner.members[0]!));
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(result.current.error?.kind).toBe("owner_only");
    expect(family().members).toEqual(owner.members);
  });
});

describe("join and leave", () => {
  it("a malformed code is invalid_code with no request", async () => {
    const { wrapper, requests } = setup();
    const { result } = renderHook(() => useJoinFamily(), { wrapper });
    act(() => result.current.mutate("K0MP-2QX"));
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(result.current.error).toMatchObject({ kind: "invalid_code" });
    expect(requests).toEqual([]);
  });

  it("join sends the normalized code; every cache drops, the family is the joined one and /me reloads as a member", async () => {
    const { qc, wrapper, requests, family } = setup((m, p) => {
      if (m === "POST" && p === "/v1/family/join") return { status: 200, body: member };
      if (m === "GET" && p === "/v1/me") return { status: 200, body: meMemberFixture };
      return undefined;
    });
    qc.setQueryData(accountKeys.me, meFixture);
    qc.setQueryData(["categories"], [{ id: "cat-old" }]);
    qc.setQueryData(["overview", "2026-11"], { month: "2026-11" });
    const { result } = renderHook(() => ({ join: useJoinFamily(), caps: useCapabilities() }), { wrapper });
    expect(result.current.caps.capabilities.canManageBanks).toBe(true);
    act(() => result.current.join.mutate("k7mp-2qxr"));
    await waitFor(() => expect(result.current.join.isSuccess).toBe(true));
    expect(requests.find((r) => r.path === "/v1/family/join")!.body).toEqual({ code: "K7MP2QXR" });
    expect(qc.getQueryData(["categories"])).toBeUndefined();
    expect(qc.getQueryData(["overview", "2026-11"])).toBeUndefined();
    expect(family()).toEqual(member);
    expect(result.current.caps.capabilities).toMatchObject({ canManageBanks: false, canLeaveFamily: true });
  });

  it("join errors keep the data: has_banks", async () => {
    const { qc, wrapper } = setup(() => ({ status: 409, body: { code: "has_banks", message: "Remove your linked banks before joining a family.", field: null } }));
    qc.setQueryData(["categories"], [{ id: "cat-old" }]);
    const { result } = renderHook(() => useJoinFamily(), { wrapper });
    act(() => result.current.mutate("K7MP2QXR"));
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(result.current.error?.kind).toBe("has_banks");
    expect(qc.getQueryData(["categories"])).toEqual([{ id: "cat-old" }]);
  });

  it("leave: when /me still fails, it's Ok but /me stays empty, so owner-only controls stay off", async () => {
    const { qc, wrapper } = setup((m, p) => {
      if (m === "POST" && p === "/v1/family/leave") return { status: 204 };
      if (m === "GET" && p === "/v1/me") return BOOM;
      return undefined;
    });
    qc.setQueryData(accountKeys.me, meMemberFixture);
    const { result } = renderHook(() => ({ leave: useLeaveFamily(), me: useMe(), caps: useCapabilities() }), { wrapper });
    act(() => result.current.leave.mutate());
    await waitFor(() => expect(result.current.leave.isSuccess).toBe(true), { timeout: 3000 });
    await waitFor(() => expect(result.current.me.isError).toBe(true));
    expect(result.current.me.data).toBeUndefined();
    expect(result.current.caps.capabilities.canManageBanks).toBe(false);
    expect(result.current.caps.capabilities.canLeaveFamily).toBe(false);
  });

  it("swapDataSet without a family refetches the family on screen", async () => {
    const { qc, wrapper, requests } = setup((m, p) => {
      if (m === "GET" && p === "/v1/family") return { status: 200, body: { ...owner, members: [], invites: [] } };
      if (m === "GET" && p === "/v1/me") return { status: 200, body: meFixture };
      return undefined;
    });
    const { result } = renderHook(() => useQueryFamily(), { wrapper });
    await act(() => swapDataSet(qc, holder.api, null));
    await waitFor(() => expect(result.current?.members).toEqual([]));
    expect(requests.some((r) => r.path === "/v1/family")).toBe(true);
  });
});

function useQueryFamily() {
  return useFamily().data;
}
