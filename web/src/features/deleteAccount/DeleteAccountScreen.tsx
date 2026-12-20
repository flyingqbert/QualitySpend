import { ButtonLink, Card } from "@/ui";
import { DELETE_ACCOUNT_PAGE as T, SUPPORT_EMAIL } from "./strings";
import styles from "./DeleteAccountScreen.module.css";

/**
 * How to delete an account, for anyone (no session needed): the in-app steps, the web route, what's deleted and kept,
 * and an address for people who can't sign in. Static: no data loads here.
 */
export function DeleteAccountScreen() {
  return (
    <main id="main" className={styles.page}>
      <div className={styles.column}>
        <header className={styles.header}>
          <p className={styles.brand}>QualitySpend</p>
          <h1 className={styles.title}>{T.title}</h1>
          <p className={styles.intro}>{T.intro}</p>
        </header>

        <Card>
          <section className={styles.section} aria-labelledby="in-app">
            <h2 id="in-app" className={styles.sectionTitle}>{T.inAppTitle}</h2>
            <ol className={styles.list}>
              {T.inAppSteps.map((step) => (
                <li key={step}>{step}</li>
              ))}
            </ol>
          </section>
        </Card>

        <Card>
          <section className={styles.section} aria-labelledby="on-web">
            <h2 id="on-web" className={styles.sectionTitle}>{T.onWebTitle}</h2>
            <p className={styles.text}>{T.onWebText}</p>
            <div className={styles.actions}>
              <ButtonLink href="/sign-in/" variant="primary">
                {T.signIn}
              </ButtonLink>
            </div>
          </section>
        </Card>

        <Card>
          <section className={styles.section} aria-labelledby="deleted">
            <h2 id="deleted" className={styles.sectionTitle}>{T.deletedTitle}</h2>
            <ul className={styles.list}>
              {T.deleted.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ul>
            <p className={styles.text}>{T.familyOwner}</p>
            <p className={styles.text}>{T.familyMember}</p>
          </section>
        </Card>

        <Card>
          <section className={styles.section} aria-labelledby="kept">
            <h2 id="kept" className={styles.sectionTitle}>{T.keptTitle}</h2>
            <ul className={styles.list}>
              {T.kept.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ul>
          </section>
        </Card>

        <Card>
          <section className={styles.section} aria-labelledby="help">
            <h2 id="help" className={styles.sectionTitle}>{T.helpTitle}</h2>
            <p className={styles.text}>{T.helpText}</p>
            <p className={styles.text}>
              <a className={styles.link} href={`mailto:${SUPPORT_EMAIL}?subject=${encodeURIComponent("Delete my QualitySpend account")}`}>
                {SUPPORT_EMAIL}
              </a>
            </p>
          </section>
        </Card>
      </div>
    </main>
  );
}
