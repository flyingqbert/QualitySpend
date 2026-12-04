"use client";

import dynamic from "next/dynamic";
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { GLOBAL_SHORTCUTS, matchShortcut } from "@/ui/keys";
import { useShortcuts } from "@/ui/shortcuts";
import { useIsMac } from "./platform";

/**
 * The command palette and the `?` help (PLAN §2, P5), for the signed-in shell. Both load on first use, in their own
 * chunks, so neither is in any page's first-load JS; they're fetched in the background once the page is idle, so the
 * first Cmd/Ctrl+K opens at once.
 *
 * Keys (`GLOBAL_SHORTCUTS`): Cmd/Ctrl+K opens the palette from anywhere, text fields included, and closes it again; it's
 * a chord, so it stays on with Accounts › Keyboard shortcuts off. `?` (a single key: off with that setting) opens the
 * help unless focus is in a text field or a dialog. Neither acts over another dialog, or when a screen has already
 * handled the key.
 */

const loadPalette = () => import("@/features/palette/Palette");
const loadHelp = () => import("./HelpDialog");
const Palette = dynamic(() => loadPalette().then((m) => m.Palette), { ssr: false });
const HelpDialog = dynamic(() => loadHelp().then((m) => m.HelpDialog), { ssr: false });

interface CommandsApi {
  openPalette: () => void;
  openHelp: () => void;
}

const CommandsContext = createContext<CommandsApi | null>(null);

export function useCommands(): CommandsApi {
  const v = useContext(CommandsContext);
  if (!v) throw new Error("useCommands needs a <CommandsProvider> above it");
  return v;
}

const TYPING = "input, textarea, select, [contenteditable]:not([contenteditable='false'])";
const DIALOG = "[role='dialog'], [role='alertdialog']";

/** [enabled]: signed in (the palette reads the API). */
export function CommandsProvider({ enabled, children }: { enabled: boolean; children: ReactNode }) {
  // null: never opened (not loaded); then open or closed, kept mounted so an action it started can finish.
  const [palette, setPalette] = useState<boolean | null>(null);
  const [help, setHelp] = useState<boolean | null>(null);
  const [letters] = useShortcuts();
  const mac = useIsMac() ?? false;
  const paletteOpen = useRef(false);
  useEffect(() => {
    paletteOpen.current = palette === true;
  }, [palette]);

  const openPalette = useCallback(() => setPalette(true), []);
  const openHelp = useCallback(() => setHelp(true), []);

  useEffect(() => {
    if (!enabled) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.defaultPrevented) return;
      const action = matchShortcut(GLOBAL_SHORTCUTS, e, { letters, mac });
      if (!action) return;
      const target = e.target instanceof Element ? e.target : null;
      if (action === "palette") {
        if (paletteOpen.current) {
          e.preventDefault();
          setPalette(false);
          return;
        }
        if (document.querySelector(DIALOG)) return;
        e.preventDefault();
        setPalette(true);
      } else {
        if (target?.closest(TYPING) || target?.closest(DIALOG) || document.querySelector(DIALOG)) return;
        e.preventDefault();
        setHelp(true);
      }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [enabled, letters, mac]);

  // Fetch both chunks once the page has settled.
  useEffect(() => {
    if (!enabled) return;
    const w = window as Window & { requestIdleCallback?: (cb: () => void, o?: { timeout: number }) => number; cancelIdleCallback?: (id: number) => void };
    const load = () => {
      void loadPalette().catch(() => undefined);
      void loadHelp().catch(() => undefined);
    };
    const timer = window.setTimeout(() => {
      if (w.requestIdleCallback) w.requestIdleCallback(load, { timeout: 5_000 });
      else load();
    }, 3_000);
    return () => window.clearTimeout(timer);
  }, [enabled]);

  const api = useMemo(() => ({ openPalette, openHelp }), [openPalette, openHelp]);
  return (
    <CommandsContext.Provider value={api}>
      {children}
      {enabled && palette !== null ? <Palette open={palette} onOpenChange={setPalette} onHelp={openHelp} /> : null}
      {enabled && help !== null ? <HelpDialog open={help} onOpenChange={setHelp} /> : null}
    </CommandsContext.Provider>
  );
}
