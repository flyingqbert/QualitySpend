"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { fromCode } from "@/api/errors";
import { clearReturnTo, readReturnTo } from "@/auth/returnTo";
import { useSession } from "@/auth/SessionProvider";
import { FAMILY } from "@/features/family/strings";
import { Card, InfoNote, InlineErrorBanner } from "@/ui";
import { DevSignIn } from "./DevSignIn";
import { IdentitySignIn } from "./IdentitySignIn";
import { SIGN_IN } from "./strings";
import styles from "./SignInScreen.module.css";

/** Why the last session ended, worded like Android's sign-in screen (AppError.message). */
const REASONS = new Set(["device_signed_out", "account_deleted", "not_invited", "unauthorized"]);

/**
 * Sign in: Google, Apple and email (Firebase) when this build has Firebase config; local dev builds also offer the
 * dev user. A session that ended by itself (`?reason=`) says why, in Android's words.
 */
export function SignInScreen() {
  const { status, identity } = useSession();
  const router = useRouter();
  const reason = useSearchParams().get("reason");
  // An invite link opened while signed out (`/join/?code=…`) is where sign-in goes back to; else Overview. Read after
  // mount (the static page has no storage), and navigated once (Dev sign-in and the status change both ask).
  const [next, setNext] = useState<string | null>(null);
  useEffect(() => setNext(readReturnTo()), []);
  const went = useRef(false);
  const goOn = useCallback(() => {
    if (went.current) return;
    went.current = true;
    const to = readReturnTo() ?? "/";
    clearReturnTo();
    router.replace(to);
  }, [router]);

  useEffect(() => {
    if (status === "signedIn") goOn();
  }, [status, goOn]);

  return (
    <main id="main" className={styles.page}>
      <div className={styles.column}>
        <header className={styles.header}>
          <h1 className={styles.title}>QualitySpend</h1>
          <p className={styles.tagline}>{SIGN_IN.tagline}</p>
        </header>
        {reason && REASONS.has(reason) ? <InlineErrorBanner icon="Lock" message={fromCode(401, reason, null).message} /> : null}
        {next ? <InfoNote icon="People">{FAMILY.signInForInvite}</InfoNote> : null}
        {identity ? <IdentitySignIn identity={identity} /> : null}
        {process.env.NEXT_PUBLIC_DEV_AUTH === "1" ? (
          <DevSignIn onSignedIn={goOn} />
        ) : identity ? null : (
          <Card>
            <p className={styles.note}>{SIGN_IN.unavailable}</p>
          </Card>
        )}
      </div>
    </main>
  );
}
