"use client";

import { useState } from "react";
import { useSession } from "@/auth/SessionProvider";
import { cleanDevUser } from "@/auth/devAuth";
import { DEFAULT_API_BASE, isLocalApiBase } from "@/config";
import { Button, Card, TextField } from "@/ui";
import styles from "./SignInScreen.module.css";

/**
 * Local dev builds only (NEXT_PUBLIC_DEV_AUTH=1 and a local API): signs in as `Bearer dev-<name>`, like Android's
 * "Continue as dev user". Production builds never contain this (the bundle check in `pnpm check`).
 */
export function DevSignIn({ onSignedIn }: { onSignedIn: () => void }) {
  const { signInDev } = useSession();
  const [name, setName] = useState("matt");
  const [server, setServer] = useState(DEFAULT_API_BASE);
  const [error, setError] = useState<string | undefined>();

  return (
    <Card as="section" title="Continue as dev user">
      <form
        className={styles.form}
        onSubmit={(e) => {
          e.preventDefault();
          if (!isLocalApiBase(server)) {
            setError("Use a local server: localhost or 127.0.0.1.");
            return;
          }
          if (signInDev(name, server)) onSignedIn();
        }}
      >
        <p className={styles.note}>Local builds only. The backend must run with DEV_AUTH_ENABLED=true.</p>
        <TextField label="User name" value={name} onValueChange={setName} autoComplete="off" spellCheck={false} />
        <TextField
          label="Server"
          value={server}
          onValueChange={(v) => {
            setServer(v);
            setError(undefined);
          }}
          error={error}
          inputMode="url"
          autoComplete="off"
          spellCheck={false}
        />
        <p className={styles.note}>Signs in as Bearer dev-{cleanDevUser(name)}.</p>
        <Button type="submit" variant="primary" size="large" fullWidth>
          Continue
        </Button>
      </form>
    </Card>
  );
}
