"use client";

import { createContext, useContext, useState, type ReactNode } from "react";
import { DEFAULT_API_BASE } from "@/config";
import type { BankLogo } from "@/display/accounts";
import styles from "./BankLogoTile.module.css";

/** The API origin logo URLs are relative to (the signed-in session's; the shell provides it). */
export const BankLogoBase = createContext<string>(DEFAULT_API_BASE);

/**
 * Twin of Android's `BankLogoTile` (design/bank-logos/plan.md §2.2, §9): a bank's logo on its brand plate (`bankLogo`:
 * opaque, the same in light and dark; a hairline when there's no brand color). `row` (28px, Overview's bank rows and the
 * pinned re-auth rows) or `card` (Accounts' bank cards, the same footprint as today's 2.5rem tile). With no [logo],
 * while the image loads, or when it fails: [fallback] (today's icon or tile), centered in the same footprint, so nothing
 * moves when the logo arrives; no fade, no placeholder, no error. A plain same-origin `<img alt="">`: the browser's
 * HTTP cache keys it by its versioned URL. Decorative: never a tap target or a state signal.
 */
export function BankLogoTile({ logo, size, fallback }: { logo: BankLogo | null; size: "row" | "card"; fallback: ReactNode }) {
  const base = useContext(BankLogoBase);
  const src = logo ? base + logo.url : null;
  // Per URL, so a new version starts over; failures live only as long as this row (the next screen load retries).
  const [done, setDone] = useState<{ src: string; ok: boolean } | null>(null);
  const status = src === null ? "none" : done?.src === src ? (done.ok ? "loaded" : "failed") : "loading";
  const px = size === "row" ? 20 : 28;
  return (
    <span className={`${styles.slot} ${styles[size]}`} aria-hidden="true" data-bank-logo={status}>
      {status === "loaded" ? null : fallback}
      {logo && src && status !== "failed" ? (
        <span className={`${styles.tile} ${logo.hairline ? styles.hairline : ""} ${status === "loading" ? styles.pending : ""}`} style={{ backgroundColor: logo.tile }}>
          {/* A plain <img> on purpose (plan §9): static export, a tiny versioned same-origin PNG, no optimizer. */}
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img
            // A cached image can finish before React attaches onLoad: check once it's in the document.
            ref={(img) => {
              if (img?.complete && img.naturalWidth > 0 && done?.src !== src) setDone({ src, ok: true });
            }}
            src={src}
            alt=""
            width={px}
            height={px}
            decoding="async"
            className={styles.img}
            onLoad={() => setDone({ src, ok: true })}
            onError={() => setDone({ src, ok: false })}
          />
        </span>
      ) : null}
    </span>
  );
}
