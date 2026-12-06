"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useState, type FormEvent } from "react";
import type { AppError } from "@/api/errors";
import { useMe } from "@/data/account";
import { useJoinFamily } from "@/data/family";
import { capabilitiesOf, familyPersonName, inviteCodeFromPayload, normalizeInviteCode, typedInviteCode } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { Button, ButtonLink, Card, ErrorState, InfoNote, SkeletonList, TextField, useToast } from "@/ui";
import { FAMILY } from "./strings";
import styles from "./Family.module.css";

type Step = "enter" | "confirm";

/** The field as typed or pasted: a pasted invite link becomes its code; anything else is formatted as you type. */
export function codeFieldText(raw: string): string {
  return typedInviteCode(inviteCodeFromPayload(raw) ?? raw);
}

/** Android `JoinFamilyViewModel`'s error words for a failed join (back to the code for a code that didn't work). */
export function joinErrorText(e: AppError): string {
  switch (e.kind) {
    case "invalid_code":
      return FAMILY.joinInvalid;
    case "has_banks":
      return FAMILY.joinHasBanks;
    case "already_member":
      return FAMILY.joinAlreadyMember;
    default:
      // has_members, rate_limited, offline …: a failed save says why in the server's words.
      return e.message;
  }
}

/**
 * `/join/?code=…` (an invite's link or QR, or Family › Join a family): type or paste the code, confirm that this
 * account's own data is replaced, join; then Overview, on the family's data. A link with a whole code starts at the
 * confirm step (one click, like a scan on Android). Signed out, the shell sends it through Sign in and back here.
 */
export function JoinScreen() {
  const params = useSearchParams();
  const router = useRouter();
  const toast = useToast();
  const join = useJoinFamily();
  const meQuery = useMe();
  const me = meQuery.data;
  const capabilities = capabilitiesOf(me);
  const initial = codeFieldText(params.get("code") ?? "");
  const [code, setCode] = useState(initial);
  const [step, setStep] = useState<Step>(normalizeInviteCode(initial) ? "confirm" : "enter");
  const [error, setError] = useState<string | null>(null);
  // Joined: keep the joining state until Overview opens (the new role arrives first).
  const [joined, setJoined] = useState(false);
  const busy = join.isPending || joined;

  const onContinue = (e: FormEvent) => {
    e.preventDefault();
    if (normalizeInviteCode(code)) {
      setStep("confirm");
      setError(null);
    } else {
      setError(FAMILY.joinInvalid);
    }
  };

  const onJoin = () => {
    if (busy) return;
    setError(null);
    join.mutate(code, {
      onSuccess: (family) => {
        setJoined(true);
        toast.show({ message: FAMILY.joinedMessage(familyPersonName(family.owner.name, family.owner.email)) });
        router.replace("/");
      },
      onError: (e) => {
        if (e.kind === "invalid_code") setStep("enter");
        setError(joinErrorText(e));
      },
    });
  };

  const confirming = step === "confirm";
  let body;
  if (!me && !busy) {
    body = meQuery.error ? (
      <ErrorState message={meQuery.error.readMessage} onRetry={() => void meQuery.refetch()} retrying={meQuery.isFetching} />
    ) : (
      <SkeletonList rows={2} />
    );
  } else if (!capabilities.canJoinFamily && !busy) {
    // A member: the server would refuse; say how instead of letting them try.
    body = (
      <Card className={styles.joinCard}>
        <p className={styles.bodyText}>{FAMILY.joinAlreadyMember}</p>
        <ButtonLink href="/family/" variant="primary" fullWidth>
          {FAMILY.openFamily}
        </ButtonLink>
      </Card>
    );
  } else if (confirming) {
    body = (
      <Card className={styles.joinCard}>
        <p className={styles.codeLine}>{FAMILY.joinConfirmCode(code)}</p>
        <p className={styles.bodyText}>{FAMILY.joinConfirmBody}</p>
        <div role="alert" className={styles.alert}>
          {error ? <InfoNote icon="Warning" tone="error">{error}</InfoNote> : null}
        </div>
        <div className={styles.actions}>
          <Button variant="primary" fullWidth onClick={onJoin} loading={busy} loadingText={FAMILY.joining}>
            {FAMILY.joinConfirm}
          </Button>
          <Button
            variant="text"
            muted
            fullWidth
            disabled={busy}
            onClick={() => {
              setStep("enter");
              setError(null);
            }}
          >
            {FAMILY.joinBack}
          </Button>
        </div>
      </Card>
    );
  } else {
    body = (
      <Card className={styles.joinCard}>
        <form noValidate className={styles.form} onSubmit={onContinue}>
          <p className={styles.caption}>{FAMILY.joinBody}</p>
          <TextField
            label={FAMILY.joinCode}
            value={code}
            onValueChange={(v) => {
              setCode(codeFieldText(v));
              setError(null);
            }}
            placeholder={FAMILY.joinCodePlaceholder}
            error={error ?? undefined}
            autoComplete="off"
            autoCapitalize="characters"
            spellCheck={false}
            // Typing is the point of this step, unless a link already filled it in.
            autoFocus={code === ""}
            className={styles.codeField}
          />
          <Button type="submit" variant="primary" fullWidth disabled={!normalizeInviteCode(code)}>
            {FAMILY.joinContinue}
          </Button>
        </form>
      </Card>
    );
  }

  return (
    <>
      <PageHeader title={confirming && (capabilities.canJoinFamily || busy) ? FAMILY.joinConfirmTitle : FAMILY.joinTitle} />
      <div className={styles.page}>{body}</div>
    </>
  );
}
