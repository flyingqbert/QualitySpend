/**
 * Golden parity for Family accounts: the TypeScript ports of `InviteCodes`, `FamilyDisplay.expiryText`, `FamilyRole.from`
 * and its capabilities, display names and `deleteAccountDeletesFamilyData` equal what `:shared` produces
 * (test/golden/family.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  INVITE_CODE_ALPHABET,
  INVITE_JOIN_URL,
  NO_CAPABILITIES,
  capabilitiesOf,
  deleteAccountDeletesFamilyData,
  familyJoinedDate,
  familyPersonName,
  familyRole,
  formatInviteCode,
  inviteCodeFromPayload,
  inviteExpiryText,
  inviteJoinUrl,
  normalizeInviteCode,
  roleCapabilities,
  typedInviteCode,
} from "@/display";
import golden from "./golden/family.json";
import ownerFamily from "./fixtures/family.json";
import memberFamily from "./fixtures/family-member.json";
import soloFamily from "./fixtures/family-solo.json";
import invite from "./fixtures/family-invite.json";
import me from "./fixtures/me.json";
import meMember from "./fixtures/me-member.json";

describe("invite codes", () => {
  it("uses the server's alphabet and link", () => {
    expect(INVITE_CODE_ALPHABET).toBe(golden.alphabet);
    expect(INVITE_JOIN_URL).toBe(golden.joinUrlPrefix);
  });
  it.each(golden.codes)("'$raw'", (c) => {
    expect(normalizeInviteCode(c.raw)).toBe(c.normalize);
    expect(formatInviteCode(c.raw)).toBe(c.format);
    expect(typedInviteCode(c.raw)).toBe(c.typed);
    expect(inviteCodeFromPayload(c.raw)).toBe(c.fromPayload);
    expect(inviteJoinUrl(c.raw)).toBe(c.joinUrl);
  });
  it("the created invite's joinUrl is the QR payload for its code", () => {
    expect(inviteJoinUrl(invite.code)).toBe(invite.joinUrl);
    expect(inviteCodeFromPayload(invite.joinUrl)).toBe(invite.code);
  });
});

describe("expiry", () => {
  it.each(golden.expiry)("$expiresAt", (c) => {
    expect(inviteExpiryText(c.expiresAt, golden.now)).toBe(c.text);
  });
});

describe("roles and capabilities", () => {
  it.each(golden.roles)("role $wire", (c) => {
    const role = familyRole(c.wire);
    expect(role).toBe(c.role);
    expect(roleCapabilities(role)).toEqual(c.capabilities);
    expect(capabilitiesOf({ role: c.wire })).toEqual(c.capabilities);
  });
  it("no me (loading, failed, just cleared) gates every owner-only control off", () => {
    expect(NO_CAPABILITIES).toEqual(golden.noMe);
    expect(capabilitiesOf(null)).toEqual(golden.noMe);
    expect(capabilitiesOf(undefined)).toEqual(golden.noMe);
  });
  it("the fixtures' /me: Matt owns, Kelly is a member of Matt's family", () => {
    expect(capabilitiesOf(me).canManageBanks).toBe(true);
    expect(capabilitiesOf(meMember).canManageBanks).toBe(false);
    expect(capabilitiesOf(meMember).canLeaveFamily).toBe(true);
    expect(meMember.familyOwnerName).toBe("Matt");
  });
});

describe("people", () => {
  it.each(golden.names)("$name / $email", (c) => {
    expect(familyPersonName(c.name, c.email)).toBe(c.displayName);
  });
  const fixtures = { owner: ownerFamily, member: memberFamily, solo: soloFamily };
  it.each(golden.families)("$name family", (c) => {
    const f = fixtures[c.name as keyof typeof fixtures];
    expect(deleteAccountDeletesFamilyData(f)).toBe(c.deleteAccountDeletesFamilyData);
    expect(familyPersonName(f.owner.name, f.owner.email)).toBe(c.ownerName);
    expect(f.members.map((m) => ({ id: m.id, text: familyJoinedDate(m.joinedAt, "America/Chicago") }))).toEqual(c.joined);
  });
});
