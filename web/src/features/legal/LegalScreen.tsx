import Link from "next/link";
import { parseLegal, renderInline } from "./markdown";
import styles from "./LegalScreen.module.css";

/**
 * A legal document (Terms of Use, Privacy Policy) as a public page: no session, no data loads. The text comes from
 * src/content/legal/*.md, read at build time by the route, so updating a policy is an edit to that file and a deploy.
 */
export function LegalScreen({ markdown }: { markdown: string }) {
  const blocks = parseLegal(markdown);
  const title = blocks.find((b): b is { kind: "h1"; text: string } => b.kind === "h1");
  const body = blocks.filter((b) => b !== title);
  return (
    <main id="main" className={styles.page}>
      <article className={styles.column}>
        <p className={styles.brand}>
          <Link href="/" className={styles.brandLink}>QualitySpend</Link>
        </p>
        {title && <h1 className={styles.title}>{title.text}</h1>}
        {body.map((b, i) => {
          switch (b.kind) {
            case "h1":
            case "h2":
              return <h2 key={i} className={styles.heading}>{b.text}</h2>;
            case "p":
              return <p key={i} className={styles.text}>{renderInline(b.text, styles.link)}</p>;
            case "ul":
              return (
                <ul key={i} className={styles.list}>
                  {b.items.map((item, j) => <li key={j}>{renderInline(item, styles.link)}</li>)}
                </ul>
              );
            case "table":
              return (
                <div key={i} className={styles.tableWrap}>
                  <table className={styles.table}>
                    <thead>
                      <tr>{b.header.map((h, j) => <th key={j} scope="col">{renderInline(h, styles.link)}</th>)}</tr>
                    </thead>
                    <tbody>
                      {b.rows.map((row, r) => (
                        <tr key={r}>
                          {row.map((c, j) =>
                            j === 0
                              ? <th key={j} scope="row">{renderInline(c, styles.link)}</th>
                              : <td key={j}>{renderInline(c, styles.link)}</td>,
                          )}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              );
          }
        })}
      </article>
    </main>
  );
}
