"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { useSession } from "@/auth/SessionProvider";
import { isLocalApiBase } from "@/config";
import { DEV_OPTIONS_TEXT, devOptionsShowsSwitch, devOptionsVisible } from "@/display";
import { BillsGuide } from "@/features/budgets/BillsGuide";
import { BackLink, PageHeader } from "@/shell/AppShell";
import { useWelcome } from "@/shell/WelcomeHost";
import { Card, LabeledSwitch, ListCard, NavigationRow } from "@/ui";
import { DevTools } from "./DevTools";
import { isDevBuild, readDevOptionsOptIn, setDevOptionsOptIn, useDevOptionsOptIn } from "./devOptions";
import { Section } from "./Section";
import { ACCOUNTS } from "./strings";
import styles from "./AccountsScreen.module.css";

/**
 * Accounts › Developer options (`/accounts/developer/`, design/onboarding/plan.md §9): launch either walkthrough as a
 * new person sees it (a replay: nothing is saved as seen); dev builds against a local API add the dev tools (Remove all
 * transactions); the production site has **Show developer options** to hide the screen again. Without the opt-in on
 * the production site, it goes back to Accounts.
 */
export function DeveloperOptionsScreen() {
  const router = useRouter();
  const { session } = useSession();
  const welcome = useWelcome();
  const optedIn = useDevOptionsOptIn();
  const [billsGuide, setBillsGuide] = useState(false);
  const debug = isDevBuild();
  // Inline check (not a shared constant) so production builds drop the dev tools and their strings.
  const devTools = process.env.NEXT_PUBLIC_DEV_AUTH === "1" && !!session && isLocalApiBase(session.apiBase);

  // Read from storage, not the hook: before hydration the hook says "off".
  useEffect(() => {
    if (!devOptionsVisible(debug, readDevOptionsOptIn())) router.replace("/accounts/");
  }, [debug, optedIn, router]);

  return (
    <>
      <PageHeader title={DEV_OPTIONS_TEXT.title} actions={<BackLink href="/accounts/">{ACCOUNTS.backToAccounts}</BackLink>} />
      <div className={styles.single}>
        <Section title={DEV_OPTIONS_TEXT.walkthroughs}>
          <ListCard>
            <NavigationRow title={DEV_OPTIONS_TEXT.showWelcome} icon="Info" onClick={welcome.replay} />
            <NavigationRow title={DEV_OPTIONS_TEXT.showBillsGuide} icon="Note" onClick={() => setBillsGuide(true)} />
          </ListCard>
          <p className={styles.caption}>{DEV_OPTIONS_TEXT.walkthroughsHelper}</p>
        </Section>
        {devTools ? <DevTools /> : null}
        {devOptionsShowsSwitch(debug) ? (
          <Card>
            <LabeledSwitch label={DEV_OPTIONS_TEXT.showSwitch} checked={optedIn} onCheckedChange={(on) => setDevOptionsOptIn(on)} />
          </Card>
        ) : null}
      </div>
      {billsGuide ? <BillsGuide onClose={() => setBillsGuide(false)} /> : null}
    </>
  );
}
