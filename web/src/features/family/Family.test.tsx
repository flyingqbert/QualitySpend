import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import createClient from "openapi-fetch";
import { beforeEach, describe, expect, it, vi } from "vitest";
import familyFixture from "../../../test/fixtures/family.json";
import memberFixture from "../../../test/fixtures/family-member.json";
import soloFixture from "../../../test/fixtures/family-solo.json";
import inviteFixture from "../../../test/fixtures/family-invite.json";
import meFixture from "../../../test/fixtures/me.json";
import meMemberFixture from "../../../test/fixtures/me-member.json";
import type { Api, ApiPaths } from "@/api/client";
import { fromCode } from "@/api/errors";
import { clearReturnTo, readReturnTo, rememberReturnTo, safeReturnPath } from "@/auth/returnTo";
import type { Me } from "@/data/account";
import type { Family } from "@/data/family";
import { deleteBody } from "@/features/accounts/AccountsScreen";
import { ACCOUNTS } from "@/features/accounts/strings";
import { ToastProvider } from "@/ui";
import { QR_INK, QR_LIGHT, qrModules, qrPath } from "@/ui/components/QrCode";
import { FamilyScreen, familyRows } from "./FamilyScreen";
import { codeFieldText, joinErrorText, JoinScreen } from "./JoinScreen";
import { FAMILY, spelledCode } from "./strings";

/**
 * Family and Join (web phase 4) against the typed client over a scripted fetch: the owner's view (people, invites,
 * Invite someone → code + QR, Withdraw, Remove), the member's (no owner-only controls, Leave → Overview), and Join
 * (a link's code goes straight to the confirm step; a code that didn't work goes back to the field).
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, replace: vi.fn(), push: vi.fn(), code: null as string | null }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: holder.push, replace: holder.replace, back: vi.fn() }),
  useSearchParams: () => new URLSearchParams(holder.code ? { code: holder.code } : {}),
}));
vi.mock("@/shell/AppShell", () => ({ PageHeader: ({ title, actions }: { title: string; actions?: React.ReactNode }) => (<header><h1>{title}</h1>{actions}</header>) }));

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;

beforeEach(() => {
  holder.replace.mockReset();
  holder.push.mockReset();
  holder.code = null;
});

function setup(ui: React.ReactElement, opts: { family?: unknown; me?: unknown; script?: Script } = {}) {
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
      let reply = await opts.script?.(req.method, path, body);
      if (!reply && req.method === "GET" && path === "/v1/family") reply = { status: 200, body: opts.family ?? familyFixture };
      if (!reply && req.method === "GET" && path === "/v1/me") reply = { status: 200, body: opts.me ?? meFixture };
      reply ??= { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>{ui}</ToastProvider>
    </QueryClientProvider>,
  );
  return { requests, qc };
}

const toast = (text: string) => screen.findByText(text, { selector: "[role=status] *, [role=status]" });

describe("Family, the owner's view", () => {
  it("lists the owner, then members with their join date, then pending invites", async () => {
    setup(<FamilyScreen />);
    const people = await screen.findByRole("list", { name: FAMILY.people });
    const rows = within(people).getAllByRole("listitem");
    expect(rows[0]).toHaveTextContent("Matt");
    expect(rows[0]).toHaveTextContent("You");
    expect(rows[0]).toHaveTextContent("Owner");
    expect(rows[1]).toHaveTextContent("Kelly");
    expect(rows[1]).toHaveTextContent("Joined Nov 20");
    expect(within(rows[0]!).queryByRole("button")).toBeNull();
    expect(within(screen.getByRole("list", { name: FAMILY.invites })).getByText("sam@example.com")).toBeInTheDocument();
    expect(screen.getByText(FAMILY.ownerNote)).toBeInTheDocument();
    // Members: the server refuses joins, so no Join a family.
    expect(screen.queryByText(FAMILY.join)).toBeNull();
    expect(screen.queryByText(FAMILY.leave)).toBeNull();
  });

  it("Invite someone: email required, then the code (spelled for screen readers), its QR and Copy link; the invite is listed", async () => {
    // The sample data's "now" (Sat, Nov 28, 2026, 3:00 pm Central): the new invite has 7 days left.
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-11-28T21:00:00Z"));
    const user = userEvent.setup();
    const { requests } = setup(<FamilyScreen />, {
      script: (m, p) => (m === "POST" && p === "/v1/family/invites" ? { status: 201, body: inviteFixture } : undefined),
    });
    await user.click(await screen.findByRole("button", { name: FAMILY.inviteSomeone }));
    const dialog = screen.getByRole("dialog", { name: FAMILY.inviteTitle });
    await user.click(within(dialog).getByRole("button", { name: FAMILY.inviteCreate }));
    expect(within(dialog).getByText(FAMILY.inviteEmailRequired)).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText(FAMILY.inviteEmail), "alex@example.com{Enter}");
    const ready = await screen.findByRole("dialog", { name: FAMILY.inviteReadyTitle });
    expect(requests.find((r) => r.method === "POST")!.body).toEqual({ email: "alex@example.com" });
    expect(within(ready).getByRole("group", { name: "Invite code K 7 M P 2 Q X R" })).toHaveTextContent("K7MP-2QXR");
    expect(within(ready).getByRole("img", { name: FAMILY.inviteQrA11y })).toBeInTheDocument();
    expect(within(ready).getByText("Expires in 7 days")).toBeInTheDocument();
    expect(within(ready).getByRole("button", { name: FAMILY.copyLink })).toBeInTheDocument();
    await user.click(within(ready).getByRole("button", { name: FAMILY.inviteDone }));
    expect(within(screen.getByRole("list", { name: FAMILY.invites })).getByText("alex@example.com")).toBeInTheDocument();
    vi.useRealTimers();
  });

  it("Remove asks first; a failure puts the person back and says why", async () => {
    const user = userEvent.setup();
    setup(<FamilyScreen />, {
      script: (m, p) => (m === "DELETE" && p === "/v1/family/members/user-kelly" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
    });
    await user.click(await screen.findByRole("button", { name: FAMILY.removeA11y("Kelly") }));
    const confirm = screen.getByRole("alertdialog", { name: FAMILY.removeTitle("Kelly") });
    await user.click(within(confirm).getByRole("button", { name: FAMILY.remove }));
    expect(await toast("Something went wrong. Try again.")).toBeInTheDocument();
    expect(within(screen.getByRole("list", { name: FAMILY.people })).getByText("Kelly")).toBeInTheDocument();
  });

  it("Withdraw: gone at once, with a toast", async () => {
    const user = userEvent.setup();
    setup(<FamilyScreen />, { script: (m, p) => (m === "DELETE" && p === "/v1/family/invites/invite-sam" ? { status: 204 } : undefined) });
    await user.click(await screen.findByRole("button", { name: FAMILY.withdrawA11y("sam@example.com") }));
    expect(await toast(FAMILY.withdrawn("sam@example.com"))).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: FAMILY.invites })).toBeNull();
  });

  it("an owner alone may join a family", async () => {
    setup(<FamilyScreen />, { family: soloFixture });
    expect(await screen.findByText(FAMILY.join)).toBeInTheDocument();
  });
});

describe("Family, a member's view", () => {
  it("no owner-only controls; Leave asks, then goes to Overview on a fresh account", async () => {
    const user = userEvent.setup();
    const { requests } = setup(<FamilyScreen />, {
      family: memberFixture,
      me: meMemberFixture,
      script: (m, p) => (m === "POST" && p === "/v1/family/leave" ? { status: 204 } : undefined),
    });
    await screen.findByRole("list", { name: FAMILY.people });
    expect(screen.queryByRole("button", { name: FAMILY.inviteSomeone })).toBeNull();
    expect(screen.queryByRole("button", { name: /^Remove/ })).toBeNull();
    expect(screen.queryByRole("list", { name: FAMILY.invites })).toBeNull();
    expect(screen.getByText(FAMILY.memberNote("Matt"))).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: FAMILY.leave }));
    const confirm = screen.getByRole("alertdialog", { name: FAMILY.leaveTitle("Matt") });
    await user.click(within(confirm).getByRole("button", { name: FAMILY.leaveConfirm }));
    await waitFor(() => expect(holder.replace).toHaveBeenCalledWith("/"));
    expect(requests.some((r) => r.method === "POST" && r.path === "/v1/family/leave")).toBe(true);
    expect(await toast(FAMILY.left)).toBeInTheDocument();
  });
});

describe("Join", () => {
  it("a link's whole code starts at the confirm step; Join swaps and goes to Overview", async () => {
    holder.code = "k7mp2qxr";
    const user = userEvent.setup();
    const { requests } = setup(<JoinScreen />, {
      script: (m, p) => (m === "POST" && p === "/v1/family/join" ? { status: 200, body: memberFixture } : undefined),
    });
    expect(await screen.findByRole("heading", { name: FAMILY.joinConfirmTitle })).toBeInTheDocument();
    expect(screen.getByText("Code K7MP-2QXR")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: FAMILY.joinConfirm }));
    await waitFor(() => expect(holder.replace).toHaveBeenCalledWith("/"));
    expect(requests.find((r) => r.path === "/v1/family/join")!.body).toEqual({ code: "K7MP2QXR" });
    expect(await toast(FAMILY.joinedMessage("Matt"))).toBeInTheDocument();
  });

  it("a code that didn't work goes back to the field and says why; has_banks stays on the confirm step", async () => {
    holder.code = "K7MP-2QXR";
    const user = userEvent.setup();
    let code = "invalid_code";
    setup(<JoinScreen />, { script: (m, p) => (m === "POST" && p === "/v1/family/join" ? { status: code === "has_banks" ? 409 : 404, body: { code, message: "x", field: null } } : undefined) });
    code = "has_banks";
    await user.click(await screen.findByRole("button", { name: FAMILY.joinConfirm }));
    expect(await screen.findByText(FAMILY.joinHasBanks)).toBeInTheDocument();
    code = "invalid_code";
    await user.click(screen.getByRole("button", { name: FAMILY.joinConfirm }));
    expect(await screen.findByText(FAMILY.joinInvalid)).toBeInTheDocument();
    expect(screen.getByLabelText(FAMILY.joinCode)).toHaveValue("K7MP-2QXR");
  });

  it("typed by hand: formatted as you type; a pasted link becomes its code; Continue once it's whole", async () => {
    const user = userEvent.setup();
    setup(<JoinScreen />);
    const field = await screen.findByLabelText(FAMILY.joinCode);
    const go = screen.getByRole("button", { name: FAMILY.joinContinue });
    await user.type(field, "k7mp2");
    expect(field).toHaveValue("K7MP-2");
    expect(go).toBeDisabled();
    await user.clear(field);
    await user.click(field);
    await user.paste("https://qualityspend.web.app/join?code=K7MP2QXR");
    expect(field).toHaveValue("K7MP-2QXR");
    await user.click(go);
    expect(screen.getByRole("heading", { name: FAMILY.joinConfirmTitle })).toBeInTheDocument();
  });

  it("a member already in a family is told how to leave first", async () => {
    setup(<JoinScreen />, { me: meMemberFixture });
    expect(await screen.findByText(FAMILY.joinAlreadyMember)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: FAMILY.openFamily })).toHaveAttribute("href", expect.stringMatching(/^\/family\/?$/));
  });
});

describe("helpers", () => {
  it("codeFieldText and joinErrorText", () => {
    expect(codeFieldText("abcd-efgh-jk")).toBe("ABCD-EFGH");
    expect(codeFieldText("http://localhost:3000/join/?code=k7mp-2qxr")).toBe("K7MP-2QXR");
    expect(joinErrorText(fromCode(404, "invalid_code", null))).toBe(FAMILY.joinInvalid);
    expect(joinErrorText(fromCode(409, "already_member", null))).toBe(FAMILY.joinAlreadyMember);
    expect(joinErrorText(fromCode(429, "rate_limited", null))).toBe("Too many tries. Wait a moment and try again.");
    expect(spelledCode("K7MP-2QXR")).toBe("K 7 M P 2 Q X R");
  });

  it("people rows: owner first, email only under a real name", () => {
    const rows = familyRows(familyFixture as unknown as Family, "America/Chicago");
    expect(rows.map((r) => [r.name, r.email, r.joined, r.isOwner])).toEqual([
      ["Matt", "matt@example.com", null, true],
      ["Kelly", "kelly@example.com", "Nov 20", false],
    ]);
    const noName = { ...(familyFixture as unknown as Family), members: [{ ...familyFixture.members[0]!, name: null }] };
    expect(familyRows(noName)[1]).toMatchObject({ name: "kelly@example.com", email: null });
  });

  it("Delete account says what goes: a member only themselves, an owner with members the family's data", () => {
    const me = meFixture as Me;
    const kelly = meMemberFixture as Me;
    expect(deleteBody(me, familyFixture as unknown as Family)).toBe(FAMILY.deleteBodyOwner);
    expect(deleteBody(me, soloFixture as unknown as Family)).toBe(ACCOUNTS.deleteBody);
    expect(deleteBody(me, undefined)).toBe(ACCOUNTS.deleteBody);
    expect(deleteBody(kelly, undefined)).toBe(FAMILY.deleteBodyMember("Matt"));
    expect(deleteBody({ ...kelly, familyOwnerName: null }, undefined)).toBe(FAMILY.deleteBodyMemberGeneric);
  });

  it("sign-in comes back only to a fresh /join link", () => {
    expect(safeReturnPath("/join/?code=K7MP2QXR")).toBe("/join/?code=K7MP2QXR");
    expect(safeReturnPath("/join?code=K7MP2QXR")).toBe("/join?code=K7MP2QXR");
    expect(safeReturnPath("//evil.example/join/")).toBeNull();
    expect(safeReturnPath("/accounts/")).toBeNull();
    expect(safeReturnPath("https://evil.example/join/")).toBeNull();
    rememberReturnTo("/join/?code=K7MP2QXR", 1_000);
    expect(readReturnTo(1_000 + 59 * 60_000)).toBe("/join/?code=K7MP2QXR");
    expect(readReturnTo(1_000 + 61 * 60_000)).toBeNull();
    clearReturnTo();
    expect(readReturnTo(1_000)).toBeNull();
    rememberReturnTo("/budgets/", 1_000);
    expect(readReturnTo(1_000)).toBeNull();
  });

  it("the QR encodes the link, dark on light in the light palette (tokens.css) in both themes", () => {
    const modules = qrModules("https://qualityspend.web.app/join?code=K7MP2QXR");
    expect(modules.length).toBeGreaterThanOrEqual(21);
    expect(modules.every((r) => r.length === modules.length)).toBe(true);
    // Finder pattern corner: dark.
    expect(modules[0]![0]).toBe(true);
    expect(qrPath([[true, false], [false, true]])).toBe("M0 0h1v1h-1zM1 1h1v1h-1z");
    const css = readFileSync(join(__dirname, "../../ui/tokens.css"), "utf8");
    const light = css.slice(css.indexOf(":root {"), css.indexOf("}", css.indexOf(":root {")));
    expect(light).toContain(`--surface: ${QR_LIGHT};`);
    expect(light).toContain(`--ink: ${QR_INK};`);
  });
});
