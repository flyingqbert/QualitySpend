"use client";

import { useEffect, useState } from "react";
import { APP_VERSION } from "@/config";

/**
 * PLAN §7: /version.json is a static file written at build time. Checked when the window regains focus, so a
 * deployed update prompts a reload before the server starts answering 426.
 */
export function useNewVersion(): boolean {
  const [available, setAvailable] = useState(false);
  useEffect(() => {
    let cancelled = false;
    const check = async () => {
      try {
        const res = await fetch("/version.json", { cache: "no-store" });
        if (!res.ok) return;
        const { version } = (await res.json()) as { version?: unknown };
        if (!cancelled && typeof version === "string" && version !== APP_VERSION) setAvailable(true);
      } catch {
        // Offline or not deployed with a version file: nothing to say.
      }
    };
    const onVisible = () => {
      if (document.visibilityState === "visible") void check();
    };
    window.addEventListener("focus", check);
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      cancelled = true;
      window.removeEventListener("focus", check);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, []);
  return available;
}
