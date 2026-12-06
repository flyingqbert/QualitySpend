"use client";

import { useMemo } from "react";
import { encode } from "uqr";
import styles from "./QrCode.module.css";

/**
 * Twin of Android's `QrCodeImage`: a QR code for [payload] (a family invite's join link). Always dark modules on a light
 * tile, in the dark theme too (phone scanners expect it), so the tile uses the light palette's surface and ink
 * (`LightQsColors`; tested against tokens.css) inside a 1px hairline. [label] is what a screen reader hears; the code
 * shown beside it is the accessible way in.
 *
 * Not in the `@/ui` barrel: import it from this file, so the QR encoder loads only with the screens that draw one.
 */
export const QR_LIGHT = "#FFFFFF";
export const QR_INK = "#17181A";

/** The QR modules for [payload] (row-major, true = dark), without a margin; empty if it can't be encoded. */
export function qrModules(payload: string): boolean[][] {
  try {
    return encode(payload, { ecc: "M", border: 0 }).data;
  } catch {
    return [];
  }
}

/** One SVG path drawing every dark module as a 1×1 square (crisp edges, no seams). */
export function qrPath(modules: readonly (readonly boolean[])[]): string {
  let d = "";
  modules.forEach((row, y) =>
    row.forEach((dark, x) => {
      if (dark) d += `M${x} ${y}h1v1h-1z`;
    }),
  );
  return d;
}

export function QrCode({ payload, label, size = 200 }: { payload: string; label: string; size?: number }) {
  const modules = useMemo(() => qrModules(payload), [payload]);
  const n = modules.length;
  return (
    <div className={styles.tile} role="img" aria-label={label} style={{ width: size, height: size, background: QR_LIGHT }}>
      {n > 0 ? (
        <svg viewBox={`0 0 ${n} ${n}`} width="100%" height="100%" shapeRendering="crispEdges" aria-hidden="true" focusable="false">
          <path d={qrPath(modules)} fill={QR_INK} />
        </svg>
      ) : null}
    </div>
  );
}
