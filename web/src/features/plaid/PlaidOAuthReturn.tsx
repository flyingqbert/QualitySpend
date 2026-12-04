"use client";

import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { useSession } from "@/auth/SessionProvider";
import { EmptyState, Spinner } from "@/ui";
import { clearLink } from "./plaidLink";
import { usePlaidLink } from "./PlaidLinkProvider";
import styles from "../signin/SignInScreen.module.css";
import own from "./PlaidOAuthReturn.module.css";

const TEXT = {
  title: "Bank linking",
  resuming: "Back from your bank. Finishing in Plaid…",
  nothingTitle: "Nothing to finish",
  nothingBody: "This bank link already finished or was started in another tab. Start again from Accounts if your bank isn't there.",
  signedOutBody: "Sign in, then link your bank again from Accounts.",
  toAccounts: "Go to Accounts",
  signIn: "Sign in",
} as const;

/**
 * Where an OAuth bank sends the browser back (`/plaid/oauth/?oauth_state_id=…`, the server's allow-listed redirect
 * URI). Resumes the Link session that the bank's page interrupted with the stored `link_token` (removed from
 * sessionStorage as it's read), then goes to Accounts, where the result shows as a toast.
 */
export function PlaidOAuthReturn() {
  const router = useRouter();
  const { status } = useSession();
  const plaid = usePlaidLink();
  const [state, setState] = useState<"resuming" | "nothing" | "signedOut">("resuming");
  const started = useRef(false);

  useEffect(() => {
    if (status === "loading" || started.current) return;
    started.current = true;
    if (status === "signedOut") {
      // Without a session the token can't be used: drop it rather than leave it behind.
      clearLink();
      setState("signedOut");
      return;
    }
    void plaid.resume(window.location.href).then((outcome) => {
      if (outcome === "nothing") setState("nothing");
      else router.replace("/accounts/");
    });
  }, [status, plaid, router]);

  return (
    <main id="main" className={styles.page}>
      <div className={styles.column}>
        <h1 className={styles.title}>{TEXT.title}</h1>
        {state === "resuming" ? (
          <p role="status" className={own.resuming}>
            <Spinner />
            <span>{TEXT.resuming}</span>
          </p>
        ) : state === "signedOut" ? (
          <EmptyState icon="Bank" title={TEXT.nothingTitle} body={TEXT.signedOutBody} actionLabel={TEXT.signIn} onAction={() => router.replace("/sign-in/")} />
        ) : (
          <EmptyState icon="Bank" title={TEXT.nothingTitle} body={TEXT.nothingBody} actionLabel={TEXT.toAccounts} onAction={() => router.replace("/accounts/")} />
        )}
      </div>
    </main>
  );
}
