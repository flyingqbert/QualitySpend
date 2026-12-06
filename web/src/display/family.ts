import { count, shortDate } from "./dates";

/**
 * Port of `:shared` FamilyDisplay.kt (`InviteCodes`, `FamilyDisplay.expiryText`) and the bits of `model/Family.kt` the
 * screens use (`FamilyRole.from`, capabilities, display names, `deleteAccountDeletesFamilyData`). Golden-tested against
 * test/golden/family.json.
 */

export const INVITE_CODE_LENGTH = 8;
/** No 0/O and 1/I/L: the server's `FamilyService` alphabet. */
export const INVITE_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
/** The QR payload's prefix; the code follows without the dash. */
export const INVITE_JOIN_URL = "https://qualityspend.web.app/join?code=";

const inAlphabet = (c: string) => INVITE_CODE_ALPHABET.includes(c);

/** `InviteCodes.normalize`: upper-cased, dashes and spaces dropped; null unless a whole, valid code. */
export function normalizeInviteCode(raw: string): string | null {
  const s = [...raw.toUpperCase()].filter((c) => c !== "-" && !/\s/.test(c)).join("");
  return s.length === INVITE_CODE_LENGTH && [...s].every(inAlphabet) ? s : null;
}

/** `InviteCodes.format`: "K7MP-2QXR"; null if it isn't a valid code. */
export function formatInviteCode(code: string): string | null {
  const n = normalizeInviteCode(code);
  return n === null ? null : `${n.slice(0, 4)}-${n.slice(4)}`;
}

/** `InviteCodes.typed`: the field as typed ("abcde" → "ABCD-E"), other characters dropped, 8 at most. */
export function typedInviteCode(raw: string): string {
  const chars = [...raw.toUpperCase()].filter(inAlphabet).slice(0, INVITE_CODE_LENGTH).join("");
  return chars.length > 4 ? `${chars.slice(0, 4)}-${chars.slice(4)}` : chars;
}

/**
 * `InviteCodes.fromPayload`: the code in a link (`…/join?code=K7MP2QXR`, any host, path `/join`) or a bare code;
 * null when it holds no valid code.
 */
export function inviteCodeFromPayload(payload: string): string | null {
  const text = payload.trim();
  const bare = normalizeInviteCode(text);
  if (bare !== null) return bare;
  const q = text.indexOf("?");
  if (q < 0) return null;
  let before = text.slice(0, q);
  if (before.includes("://")) before = before.slice(before.indexOf("://") + 3);
  const slash = before.indexOf("/");
  const path = (slash < 0 ? "" : before.slice(slash + 1)).replace(/\/+$/, "");
  if (path !== "join") return null;
  const hash = text.indexOf("#", q + 1);
  const query = text.slice(q + 1, hash < 0 ? undefined : hash);
  const param = query.split("&").find((p) => (p.includes("=") ? p.slice(0, p.indexOf("=")) : p) === "code");
  if (param === undefined) return null;
  const value = param.includes("=") ? param.slice(param.indexOf("=") + 1) : "";
  return normalizeInviteCode(value.replace(/%2D/gi, "-").replaceAll("+", " ").replaceAll("%20", " "));
}

/** `InviteCodes.joinUrl`: the QR payload for [code]; null if it isn't a valid code. */
export function inviteJoinUrl(code: string): string | null {
  const n = normalizeInviteCode(code);
  return n === null ? null : INVITE_JOIN_URL + n;
}

/** `FamilyDisplay.expiryText`, rounded down: "Expires in 6 days" … "Expires in 12 min", "Expired". */
export function inviteExpiryText(expiresAt: string | Date, now: string | Date): string {
  const left = new Date(expiresAt).getTime() - new Date(now).getTime();
  if (left <= 0) return "Expired";
  const hours = Math.floor(left / 3_600_000);
  if (hours < 1) return `Expires in ${Math.max(1, Math.floor(left / 60_000))} min`;
  const days = Math.floor(left / 86_400_000);
  if (days < 1) return `Expires in ${count(hours, "hour")}`;
  return `Expires in ${count(days, "day")}`;
}

export type FamilyRole = "owner" | "member";

/** `FamilyRole.from`: missing (an older server) is the owner; an unknown role gets the member's (fewer) rights. */
export function familyRole(wire: string | null | undefined): FamilyRole {
  return wire === null || wire === undefined || wire === "owner" ? "owner" : "member";
}

/** `FamilyCapabilities`: screens check these, never the role. */
export interface FamilyCapabilities {
  /** Link a bank, Fix connection, remove a bank. */
  canManageBanks: boolean;
  /** Show in QualitySpend, Count in Overview, savings, credit limit. */
  canEditAccountSettings: boolean;
  /** Invite, withdraw, remove. */
  canManageFamily: boolean;
  /** May enter a code (the server still refuses with banks or members). */
  canJoinFamily: boolean;
  canLeaveFamily: boolean;
}

/** `FamilyCapabilities.None`: what a screen gets while `me` is loading or failed. */
export const NO_CAPABILITIES: FamilyCapabilities = Object.freeze({
  canManageBanks: false,
  canEditAccountSettings: false,
  canManageFamily: false,
  canJoinFamily: false,
  canLeaveFamily: false,
});

const OWNER: FamilyCapabilities = Object.freeze({ canManageBanks: true, canEditAccountSettings: true, canManageFamily: true, canJoinFamily: true, canLeaveFamily: false });
const MEMBER: FamilyCapabilities = Object.freeze({ canManageBanks: false, canEditAccountSettings: false, canManageFamily: false, canJoinFamily: false, canLeaveFamily: true });

export const roleCapabilities = (role: FamilyRole): FamilyCapabilities => (role === "owner" ? OWNER : MEMBER);

/** `FamilyCapabilities.of(me)`: [NO_CAPABILITIES] while `me` has no value; never a fallback role. */
export function capabilitiesOf(me: { role?: string | null } | null | undefined): FamilyCapabilities {
  return me ? roleCapabilities(familyRole(me.role)) : NO_CAPABILITIES;
}

/** Name, else email, else "Someone" (`FamilyPerson.displayName`). */
export function familyPersonName(name: string | null | undefined, email: string | null | undefined): string {
  return name?.trim() || email?.trim() || "Someone";
}

/** An owner with members: Delete account deletes the family's data too (`Family.deleteAccountDeletesFamilyData`). */
export function deleteAccountDeletesFamilyData(family: { role: string; members: readonly unknown[] }): boolean {
  return familyRole(family.role) === "owner" && family.members.length > 0;
}

/** A member's join date in [timeZone] ("Nov 20"), shown as "Joined Nov 20". */
export function familyJoinedDate(joinedAt: string, timeZone?: string): string {
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date(joinedAt));
  return shortDate(parts);
}
