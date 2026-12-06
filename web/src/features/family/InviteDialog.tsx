"use client";

import { useId, useState, type FormEvent } from "react";
import { useCreateInvite, type CreatedInvite } from "@/data/family";
import { formatInviteCode, inviteExpiryText } from "@/display";
import { Button, Sheet, TextField, useToast } from "@/ui";
import { QrCode } from "@/ui/components/QrCode";
import { FAMILY, spelledCode } from "./strings";
import styles from "./Family.module.css";

/**
 * Invite someone (Android `InviteSheet`): their email, then the code (large), its QR (the server's join link) and Copy
 * link. The code is shown only here, once; inviting the same email again makes a new one. Not optimistic: the invite is
 * listed once the server made it.
 */
export function InviteDialog({ onClose, inline = false }: { onClose: () => void; inline?: boolean }) {
  const create = useCreateInvite();
  const [email, setEmail] = useState("");
  const [error, setError] = useState<string | undefined>();
  const [created, setCreated] = useState<CreatedInvite | null>(null);
  const formId = useId();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (create.isPending) return;
    if (email.trim() === "") {
      setError(FAMILY.inviteEmailRequired);
      return;
    }
    create.mutate(email, {
      onSuccess: setCreated,
      // A failed save says why in the server's words (`.message`), under the field it's about.
      onError: (err) => setError(err.message),
    });
  };

  return (
    <Sheet
      open
      inline={inline}
      onOpenChange={(o) => {
        if (!o && !create.isPending) onClose();
      }}
      title={created ? FAMILY.inviteReadyTitle : FAMILY.inviteTitle}
      subtitle={created ? FAMILY.inviteReadySubtitle(created.email) : undefined}
      footer={
        created ? (
          <div className={styles.footer}>
            <CopyLink url={created.joinUrl} />
            <Button fullWidth onClick={onClose}>
              {FAMILY.inviteDone}
            </Button>
          </div>
        ) : (
          <Button type="submit" form={formId} variant="primary" fullWidth loading={create.isPending} loadingText={FAMILY.inviteCreating}>
            {FAMILY.inviteCreate}
          </Button>
        )
      }
    >
      {created ? (
        <CreatedInviteView invite={created} />
      ) : (
        <form id={formId} noValidate className={styles.form} onSubmit={submit}>
          <p className={styles.caption}>{FAMILY.inviteBody}</p>
          <TextField
            label={FAMILY.inviteEmail}
            value={email}
            onValueChange={(v) => {
              setEmail(v);
              setError(undefined);
            }}
            placeholder={FAMILY.inviteEmailPlaceholder}
            error={error}
            type="email"
            autoComplete="off"
            autoCapitalize="none"
            spellCheck={false}
            inputMode="email"
            autoFocus
          />
        </form>
      )}
    </Sheet>
  );
}

/** The code, its QR, when it expires and how to use it. */
function CreatedInviteView({ invite }: { invite: CreatedInvite }) {
  const code = formatInviteCode(invite.code) ?? invite.code;
  return (
    <div className={styles.created}>
      <div className={styles.codeBlock} role="group" aria-label={FAMILY.inviteCodeA11y(spelledCode(code))}>
        <span className={styles.codeLabel} aria-hidden="true">
          {FAMILY.inviteCodeLabel}
        </span>
        <span className={styles.code} aria-hidden="true">
          {code}
        </span>
      </div>
      <QrCode payload={invite.joinUrl} label={FAMILY.inviteQrA11y} />
      <p className={styles.expiry}>{inviteExpiryText(invite.expiresAt, new Date())}</p>
      <p className={`${styles.caption} ${styles.center}`}>{FAMILY.inviteHow}</p>
    </div>
  );
}

/** Copies the join link (the QR's payload); says so in a toast. */
function CopyLink({ url }: { url: string }) {
  const toast = useToast();
  return (
    <Button
      variant="primary"
      fullWidth
      onClick={() =>
        // No clipboard (an insecure origin, an old browser) rejects like a refused permission.
        void Promise.resolve()
          .then(() => navigator.clipboard.writeText(url))
          .then(() => toast.show({ message: FAMILY.linkCopied }))
          .catch(() => toast.show({ message: FAMILY.copyFailed }))
      }
    >
      {FAMILY.copyLink}
    </Button>
  );
}
