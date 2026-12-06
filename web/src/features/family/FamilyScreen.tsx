"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import {
  useFamily,
  useLeaveFamily,
  useRemoveMember,
  useWithdrawInvite,
  type Family,
  type FamilyInvite,
  type FamilyMember,
} from "@/data/family";
import { familyJoinedDate, familyPersonName, familyRole, inviteExpiryText, roleCapabilities } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { Button, ConfirmDialog, ErrorState, Icon, InfoNote, InlineErrorBanner, ListCard, NavigationRow, RoleChip, SkeletonList, useToast } from "@/ui";
import { InviteDialog } from "./InviteDialog";
import { FAMILY } from "./strings";
import styles from "./Family.module.css";

/** One person: the owner first, then members oldest first (Android `FamilyPersonRow`). */
interface PersonRow {
  id: string;
  name: string;
  /** Under the name when it isn't already the name. */
  email: string | null;
  /** "Nov 20" for a member; null for the owner. */
  joined: string | null;
  isYou: boolean;
  isOwner: boolean;
  member: FamilyMember | null;
}

/** Android's `familyUiState`: the rows, from the server's family as sent. */
export function familyRows(f: Family, timeZone?: string): PersonRow[] {
  const owner: PersonRow = {
    id: f.owner.id,
    name: familyPersonName(f.owner.name, f.owner.email),
    email: f.owner.name?.trim() ? (f.owner.email ?? null) : null,
    joined: null,
    isYou: f.owner.isYou,
    isOwner: true,
    member: null,
  };
  return [
    owner,
    ...f.members.map((m) => ({
      id: m.id,
      name: familyPersonName(m.name, m.email),
      email: m.name?.trim() ? (m.email ?? null) : null,
      joined: familyJoinedDate(m.joinedAt, timeZone),
      isYou: m.isYou,
      isOwner: false,
      member: m,
    })),
  ];
}

/**
 * Accounts › Family (Android `FamilyScreen`): who's in the family, pending invites, and (owner) Invite someone, Withdraw
 * and Remove; (member) Leave family. Owner-only controls follow the family's own role (`family.capabilities`).
 */
export function FamilyScreen() {
  const family = useFamily();
  const router = useRouter();
  const toast = useToast();
  const withdraw = useWithdrawInvite();
  const remove = useRemoveMember();
  const leave = useLeaveFamily();
  const [inviting, setInviting] = useState(false);
  const [removing, setRemoving] = useState<PersonRow | null>(null);
  const [leaving, setLeaving] = useState(false);

  const f = family.data;
  const caps = f ? roleCapabilities(familyRole(f.role)) : null;
  const ownerName = f ? familyPersonName(f.owner.name, f.owner.email) : FAMILY.ownerFallback;
  const now = family.dataUpdatedAt ? new Date(family.dataUpdatedAt) : new Date();
  const retry = () => void family.refetch();

  let body;
  if (!f || !caps) {
    body = family.error ? (
      <ErrorState message={family.error.readMessage} onRetry={retry} retrying={family.isFetching} />
    ) : (
      <SkeletonList rows={3} label={FAMILY.loading} />
    );
  } else {
    const rows = familyRows(f);
    const invites = caps.canManageFamily ? f.invites : [];
    body = (
      <>
        {family.error ? <InlineErrorBanner message={family.error.readMessage} onRetry={retry} /> : null}
        <section aria-labelledby="family-people" className={styles.section}>
          <h2 id="family-people" className={styles.sectionTitle}>
            {FAMILY.people}
          </h2>
          <ListCard as="ul" aria-labelledby="family-people">
            {rows.map((p) => (
              <Person key={p.id} person={p} onRemove={caps.canManageFamily && p.member && !p.isYou ? () => setRemoving(p) : undefined} />
            ))}
          </ListCard>
        </section>
        {invites.length ? (
          <section aria-labelledby="family-invites" className={styles.section}>
            <h2 id="family-invites" className={styles.sectionTitle}>
              {FAMILY.invites}
            </h2>
            <ListCard as="ul" aria-labelledby="family-invites">
              {invites.map((i) => (
                <Invite
                  key={i.id}
                  invite={i}
                  expiry={inviteExpiryText(i.expiresAt, now)}
                  onWithdraw={() =>
                    withdraw.mutate(i, {
                      onSuccess: () => toast.show({ message: FAMILY.withdrawn(i.email) }),
                      onError: (e) => toast.show({ message: e.message }),
                    })
                  }
                />
              ))}
            </ListCard>
          </section>
        ) : null}
        <InfoNote icon="People">{caps.canManageFamily ? FAMILY.ownerNote : FAMILY.memberNote(ownerName)}</InfoNote>
        {/* An owner with nobody else in their family may join one (with members the server refuses). */}
        {caps.canJoinFamily && f.members.length === 0 ? (
          <ListCard>
            <NavigationRow
              title={FAMILY.join}
              subtitle={FAMILY.joinSubtitle}
              icon="QrCode"
              href="/join/"
              onClick={(e) => {
                e.preventDefault();
                router.push("/join/");
              }}
            />
          </ListCard>
        ) : null}
        {caps.canLeaveFamily ? (
          <ListCard>
            <NavigationRow title={FAMILY.leave} icon="SignOut" showChevron={false} onClick={() => setLeaving(true)} />
          </ListCard>
        ) : null}
      </>
    );
  }

  return (
    <>
      <PageHeader
        title={FAMILY.title}
        actions={
          caps?.canManageFamily ? (
            <Button variant="primary" icon="Plus" onClick={() => setInviting(true)}>
              {FAMILY.inviteSomeone}
            </Button>
          ) : null
        }
      />
      <div className={styles.page}>{body}</div>
      {inviting ? <InviteDialog onClose={() => setInviting(false)} /> : null}
      <ConfirmDialog
        open={removing !== null}
        onOpenChange={(o) => {
          if (!o) setRemoving(null);
        }}
        title={removing ? FAMILY.removeTitle(removing.name) : ""}
        body={removing ? FAMILY.removeBody(removing.name) : ""}
        confirmLabel={FAMILY.remove}
        onConfirm={() => {
          const p = removing;
          setRemoving(null);
          if (!p?.member) return;
          // Optimistic: the row leaves at once and comes back if the server says no.
          remove.mutate(p.member, {
            onSuccess: () => toast.show({ message: FAMILY.removed(p.name) }),
            onError: (e) => toast.show({ message: e.message }),
          });
        }}
      />
      <ConfirmDialog
        open={leaving}
        onOpenChange={(o) => {
          if (!leave.isPending) setLeaving(o);
        }}
        title={FAMILY.leaveTitle(ownerName)}
        body={FAMILY.leaveBody(ownerName)}
        confirmLabel={FAMILY.leaveConfirm}
        loading={leave.isPending}
        loadingText={FAMILY.leaving}
        onConfirm={() =>
          leave.mutate(undefined, {
            onSuccess: () => {
              setLeaving(false);
              toast.show({ message: FAMILY.left });
              router.replace("/");
            },
            onError: (e) => {
              setLeaving(false);
              toast.show({ message: e.message });
            },
          })
        }
      />
    </>
  );
}

function Person({ person: p, onRemove }: { person: PersonRow; onRemove?: () => void }) {
  return (
    <li className={styles.row}>
      <span className={styles.rowMain}>
        <Icon name="Person" size={20} className={styles.rowIcon} />
        <span className={styles.rowText}>
          <span className={styles.nameLine}>
            <span className={styles.name}>{p.name}</span>
            {p.isYou ? <RoleChip text={FAMILY.you} /> : null}
            {p.isOwner ? <RoleChip text={FAMILY.owner} /> : null}
          </span>
          {p.email ? <span className={styles.caption}>{p.email}</span> : null}
          {p.joined ? <span className={styles.caption}>{FAMILY.joined(p.joined)}</span> : null}
        </span>
      </span>
      {onRemove ? (
        <Button size="small" onClick={onRemove} aria-label={FAMILY.removeA11y(p.name)} className={styles.rowAction}>
          {FAMILY.remove}
        </Button>
      ) : null}
    </li>
  );
}

function Invite({ invite: i, expiry, onWithdraw }: { invite: FamilyInvite; expiry: string; onWithdraw: () => void }) {
  return (
    <li className={styles.row}>
      <span className={styles.rowMain}>
        <Icon name="Mail" size={20} className={styles.rowIcon} />
        <span className={styles.rowText}>
          <span className={styles.name}>{i.email}</span>
          <span className={styles.caption}>{expiry}</span>
        </span>
      </span>
      <Button size="small" onClick={onWithdraw} aria-label={FAMILY.withdrawA11y(i.email)} className={styles.rowAction}>
        {FAMILY.withdraw}
      </Button>
    </li>
  );
}

/** The Accounts row's trailing count ("2 people"), once more than one person is in the family. */
export function familyPeopleText(f: Family | undefined): string | undefined {
  if (!f) return undefined;
  const n = 1 + f.members.length;
  return n > 1 ? FAMILY.rowPeople(n) : undefined;
}
