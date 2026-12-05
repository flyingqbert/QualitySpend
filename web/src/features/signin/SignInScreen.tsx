"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useEffect } from "react";
import { fromCode } from "@/api/errors";
import { useSession } from "@/auth/SessionProvider";
import { Card, InlineErrorBanner } from "@/ui";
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

  useEffect(() => {
    if (status === "signedIn") router.replace("/");
  }, [status, router]);

  return (
    <main id="main" className={styles.page}>
      <div className={styles.column}>
        <header className={styles.header}>
          <h1 className={styles.title}>QualitySpend</h1>
          <p className={styles.tagline}>{SIGN_IN.tagline}</p>
        </header>
        {reason && REASONS.has(reason) ? <InlineErrorBanner icon="Lock" message={fromCode(401, reason, null).message} /> : null}
        {identity ? <IdentitySignIn identity={identity} /> : null}
        {process.env.NEXT_PUBLIC_DEV_AUTH === "1" ? (
          <DevSignIn onSignedIn={() => router.replace("/")} />
        ) : identity ? null : (
          <Card>
            <p className={styles.note}>{SIGN_IN.unavailable}</p>
          </Card>
        )}
      </div>
    </main>
  );
}
