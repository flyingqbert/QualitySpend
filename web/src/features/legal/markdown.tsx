import { Fragment, type ReactNode } from "react";

/**
 * Just enough Markdown for the Terms and Privacy Policy (src/content/legal/*.md): `#`/`##` headings, paragraphs,
 * `- ` bullets, `|` tables, `**bold**` and `[text](href)`. Anything else renders as plain text, so a typo in the
 * file shows up on the page rather than breaking the build.
 */
export type LegalBlock =
  | { kind: "h1" | "h2" | "p"; text: string }
  | { kind: "ul"; items: string[] }
  | { kind: "table"; header: string[]; rows: string[][] };

const cells = (line: string) => line.trim().replace(/^\||\|$/g, "").split("|").map((c) => c.trim());

export function parseLegal(md: string): LegalBlock[] {
  const blocks: LegalBlock[] = [];
  const lines = md.replace(/\r\n/g, "\n").split("\n");
  const at = (k: number) => lines[k]?.trim() ?? "";
  let i = 0;
  while (i < lines.length) {
    const line = at(i);
    if (line === "") { i++; continue; }
    if (line.startsWith("## ")) { blocks.push({ kind: "h2", text: line.slice(3) }); i++; continue; }
    if (line.startsWith("# ")) { blocks.push({ kind: "h1", text: line.slice(2) }); i++; continue; }
    if (line.startsWith("- ")) {
      const items: string[] = [];
      while (i < lines.length && at(i).startsWith("- ")) items.push(at(i++).slice(2));
      blocks.push({ kind: "ul", items });
      continue;
    }
    if (line.startsWith("|")) {
      const rows: string[][] = [];
      while (i < lines.length && at(i).startsWith("|")) rows.push(cells(at(i++)));
      const [header = [], ...rest] = rows;
      blocks.push({ kind: "table", header, rows: rest.filter((r) => !r.every((c) => /^:?-+:?$/.test(c))) });
      continue;
    }
    const para: string[] = [];
    while (i < lines.length && at(i) !== "" && !/^(#|- |\|)/.test(at(i))) para.push(at(i++));
    blocks.push({ kind: "p", text: para.join(" ") });
  }
  return blocks;
}

const INLINE = /\*\*(.+?)\*\*|\[([^\]]+)\]\(([^)\s]+)\)/g;

/** `**bold**` and `[text](href)`; links may sit inside bold. Site paths stay in the tab, other sites open safely. */
export function renderInline(text: string, linkClass?: string): ReactNode[] {
  const out: ReactNode[] = [];
  let last = 0;
  for (const m of text.matchAll(INLINE)) {
    const pos = m.index ?? 0;
    if (pos > last) out.push(text.slice(last, pos));
    if (m[1] !== undefined) {
      out.push(<strong key={pos}>{renderInline(m[1], linkClass)}</strong>);
    } else {
      const href = m[3] ?? "";
      const external = /^https?:/.test(href);
      out.push(
        <a key={pos} href={href} className={linkClass} {...(external ? { rel: "noopener noreferrer" } : {})}>
          {m[2]}
        </a>,
      );
    }
    last = pos + m[0].length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out.map((n, k) => (typeof n === "string" ? <Fragment key={`t${k}`}>{n}</Fragment> : n));
}
