"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useEffect } from "react";
import { fromCode } from "@/api/errors";
import { useSession } from "@/auth/SessionProvider";
import { Card, InlineErrorBanner } from "@/ui";
import { DevSignIn } from "./DevSignIn";
import styles from "./SignInScreen.module.css";

/** Why the last session ended, worded like Android's sign-in screen (AppError.message). */
const REASONS = new Set(["device_signed_out", "account_deleted", "unauthorized"]);

/**
 * Sign in. Google, Apple and email (Firebase) come once the web app is registered in Firebase; until then only
 * local dev builds can sign in, as the dev user.
 */
export function SignInScreen() {
  const { status } = useSession();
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
          <p className={styles.tagline}>Your household budget, synced from your bank and sorted in seconds.</p>
        </header>
        {reason && REASONS.has(reason) ? <InlineErrorBanner icon="Lock" message={fromCode(401, reason, null).message} /> : null}
        {process.env.NEXT_PUBLIC_DEV_AUTH === "1" ? (
          <DevSignIn onSignedIn={() => router.replace("/")} />
        ) : (
          <Card>
            <p className={styles.note}>Sign-in with Google, Apple or email isn&apos;t available on the web yet.</p>
          </Card>
        )}
      </div>
    </main>
  );
}
