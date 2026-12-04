"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { EmptyState } from "@/ui";
import styles from "../signin/SignInScreen.module.css";

/**
 * Where a bank's OAuth page sends the browser back to. Resuming Plaid Link here comes with bank linking (P5); for now
 * the route exists so the static export serves it.
 */
export function PlaidOAuthReturn() {
  const router = useRouter();
  const returned = useSearchParams().has("oauth_state_id");
  return (
    <main id="main" className={styles.page}>
      <div className={styles.column}>
        <h1 className={styles.title}>Bank linking</h1>
        <EmptyState
          icon="Bank"
          title={returned ? "Back from your bank" : "Nothing to finish"}
          body="Linking a bank from the web is coming in a later release. Use the Android app to link one."
          actionLabel="Go to Accounts"
          onAction={() => router.push("/accounts/")}
        />
      </div>
    </main>
  );
}
