"use client";

import { LEGAL, showAgreement } from "./legal";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  EMAIL_FOR_SIGN_IN_KEY,
  INVALID_EMAIL,
  isEmailAddress,
  RESEND_COOLDOWN_S,
  toSignInError,
  type Identity,
  type ProviderId,
} from "@/auth/identity";
import { Button, Card, Icon, InfoNote, Sheet, Spinner, TextField } from "@/ui";
import { SIGN_IN } from "./strings";
import { AppleLogo, GoogleLogo } from "./BrandLogos";
import styles from "./SignInScreen.module.css";

function storage(): Storage | null {
  try {
    return localStorage;
  } catch {
    return null;
  }
}

/**
 * Google, Apple and email sign-in (Android's SignInButtons + EmailSignInSheet). Google and Apple open a popup (a full
 * redirect where popups are blocked); email sends a one-time link back to /sign-in/, finished here on arrival. A
 * successful sign-in flips the session, and Sign in moves on by itself.
 */
export function IdentitySignIn({ identity }: { identity: Identity }) {
  const router = useRouter();
  const [busy, setBusy] = useState<ProviderId | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [emailOpen, setEmailOpen] = useState(false);
  /** An email link opened here: "finishing" while it signs in, "confirm" when this browser doesn't know the address. */
  const [link, setLink] = useState<{ url: string; state: "finishing" | "confirm" } | null>(null);

  const finishLink = async (email: string, url: string) => {
    setLink({ url, state: "finishing" });
    setMessage(null);
    try {
      await identity.completeEmailLink(email, url);
      storage()?.removeItem(EMAIL_FOR_SIGN_IN_KEY);
    } catch (e) {
      // The link is spent (or wrong): drop it from the address bar and offer the buttons again.
      setLink(null);
      setMessage(toSignInError(e, "emailLink").message);
      router.replace("/sign-in/");
    }
  };

  // On arrival: the result of a redirect sign-in, or an email link to finish.
  const started = useRef(false);
  useEffect(() => {
    if (started.current) return;
    started.current = true;
    identity.completeRedirect().catch((e: unknown) => {
      const err = toSignInError(e, "google");
      if (!err.cancelled) setMessage(err.message);
    });
    const url = window.location.href;
    void identity.isEmailLink(url).then((isLink) => {
      if (!isLink) return;
      const email = storage()?.getItem(EMAIL_FOR_SIGN_IN_KEY);
      if (email) void finishLink(email, url);
      else setLink({ url, state: "confirm" });
    });
    // finishLink only reads stable values.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  const signIn = async (provider: ProviderId) => {
    if (busy) return;
    setBusy(provider);
    setMessage(null);
    try {
      await identity.signInWithProvider(provider);
    } catch (e) {
      const err = toSignInError(e, provider);
      if (!err.cancelled) setMessage(err.message);
    }
    setBusy(null);
  };

  if (link?.state === "finishing") {
    return (
      <Card>
        <p role="status" className={styles.finishing}>
          <Spinner />
          {SIGN_IN.finishing}
        </p>
      </Card>
    );
  }
  if (link?.state === "confirm") {
    return <ConfirmEmail onSubmit={(email) => void finishLink(email, link.url)} />;
  }

  return (
    <Card as="section" aria-label="Sign in">
      <div className={styles.buttons}>
        <div role="alert" aria-live="assertive" className={styles.message}>
          {message ? (
            <InfoNote icon="Warning" tone="error">
              {message}
            </InfoNote>
          ) : null}
        </div>
        <Button
          variant="ink"
          size="large"
          fullWidth
          logo={<AppleLogo />}
          disabled={busy !== null && busy !== "apple"}
          loading={busy === "apple"}
          loadingText={SIGN_IN.openingApple}
          onClick={() => void signIn("apple")}
        >
          {SIGN_IN.apple}
        </Button>
        <Button
          size="large"
          fullWidth
          logo={<GoogleLogo />}
          disabled={busy !== null && busy !== "google"}
          loading={busy === "google"}
          loadingText={SIGN_IN.openingGoogle}
          onClick={() => void signIn("google")}
        >
          {SIGN_IN.google}
        </Button>
        <Button size="large" fullWidth icon="Mail" disabled={busy !== null} onClick={() => setEmailOpen(true)}>
          {SIGN_IN.email}
        </Button>
      </div>
      <p className={styles.same}>
        <Icon name="Devices" size={18} className={styles.sameIcon} />
        {SIGN_IN.sameAccount}
      </p>
      {showAgreement() ? (
        <>
          <p className={styles.terms}>{SIGN_IN.terms}</p>
          <p className={styles.legalLinks}>
            <a href={LEGAL.termsUrl ?? undefined} className={styles.legalLink}>{SIGN_IN.termsLink}</a>
            <a href={LEGAL.privacyUrl ?? undefined} className={styles.legalLink}>{SIGN_IN.privacyLink}</a>
          </p>
        </>
      ) : null}
      <EmailSheet identity={identity} open={emailOpen} onOpenChange={setEmailOpen} />
    </Card>
  );
}

/** The link was opened in a browser that didn't send it: ask for the address (Firebase checks it matches). */
function ConfirmEmail({ onSubmit }: { onSubmit: (email: string) => void }) {
  const [address, setAddress] = useState("");
  const [error, setError] = useState<string | undefined>();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!isEmailAddress(address)) {
      setError(INVALID_EMAIL);
      return;
    }
    onSubmit(address.trim());
  };
  return (
    <Card as="section" title={SIGN_IN.confirmTitle}>
      <form className={styles.form} onSubmit={submit} noValidate>
        <p className={styles.note}>{SIGN_IN.confirmIntro}</p>
        <TextField
          label={SIGN_IN.emailLabel}
          type="email"
          autoComplete="email"
          spellCheck={false}
          value={address}
          onValueChange={(v) => {
            setAddress(v);
            setError(undefined);
          }}
          error={error}
        />
        <Button type="submit" variant="primary" size="large" fullWidth>
          {SIGN_IN.confirm}
        </Button>
      </form>
    </Card>
  );
}

/** "Continue with email" → "Check your email", with a 30s resend cooldown (Android's EmailSignInSheet). */
export function EmailSheet({ identity, open, onOpenChange, inline }: { identity: Identity; open: boolean; onOpenChange: (open: boolean) => void; inline?: boolean }) {
  const [address, setAddress] = useState("");
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | undefined>();
  const [wait, setWait] = useState(0);

  useEffect(() => {
    if (wait <= 0) return;
    const t = setTimeout(() => setWait((w) => w - 1), 1000);
    return () => clearTimeout(t);
  }, [wait]);

  const send = async (to: string) => {
    setSending(true);
    setError(undefined);
    try {
      await identity.sendEmailLink(to, `${window.location.origin}/sign-in/`);
      storage()?.setItem(EMAIL_FOR_SIGN_IN_KEY, to);
      setSentTo(to);
      setWait(RESEND_COOLDOWN_S);
    } catch (e) {
      setError(toSignInError(e, "emailSend").message);
    }
    setSending(false);
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (sending) return;
    if (!isEmailAddress(address)) {
      setError(INVALID_EMAIL);
      return;
    }
    void send(address.trim());
  };

  return (
    <Sheet open={open} onOpenChange={onOpenChange} title={sentTo ? SIGN_IN.checkEmail : SIGN_IN.email} inline={inline}>
      {sentTo === null ? (
        <form className={styles.form} onSubmit={submit} noValidate>
          <p className={styles.note}>{SIGN_IN.emailIntro}</p>
          <TextField
            label={SIGN_IN.emailLabel}
            type="email"
            placeholder="you@example.com"
            autoComplete="email"
            spellCheck={false}
            value={address}
            onValueChange={(v) => {
              setAddress(v);
              setError(undefined);
            }}
            error={error}
          />
          <Button type="submit" variant="primary" size="large" fullWidth loading={sending} loadingText={SIGN_IN.sending}>
            {SIGN_IN.sendLink}
          </Button>
        </form>
      ) : (
        <div className={styles.form}>
          <p role="status" className={styles.sentText}>
            {SIGN_IN.sent(sentTo)}
          </p>
          <InfoNote icon="Clock">{SIGN_IN.linkNote}</InfoNote>
          <div role="alert" aria-live="assertive" className={styles.message}>
            {error ? (
              <InfoNote icon="Warning" tone="error">
                {error}
              </InfoNote>
            ) : null}
          </div>
          <div className={styles.sentActions}>
            {/* The countdown is information (readable muted text, like Android), not a dimmed button; no live region, or it
                would be read out every second. */}
            {wait > 0 ? (
              <p className={styles.resendWait}>{SIGN_IN.resendIn(wait)}</p>
            ) : (
              <Button variant="text" disabled={sending} onClick={() => void send(sentTo)}>
                {sending ? SIGN_IN.sending : SIGN_IN.resend}
              </Button>
            )}
            <Button
              variant="text"
              muted
              onClick={() => {
                setSentTo(null);
                setError(undefined);
              }}
            >
              {SIGN_IN.differentEmail}
            </Button>
          </div>
        </div>
      )}
    </Sheet>
  );
}
