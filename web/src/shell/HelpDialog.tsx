"use client";

import { SHORTCUT_GROUPS } from "@/ui/keys";
import { ShortcutHelp } from "@/ui/components/ShortcutHelp";
import { useMediaQuery } from "@/ui/components/useMediaQuery";
import { useShortcuts } from "@/ui/shortcuts";
import { useIsMac } from "./platform";

/** `?`: every shortcut, from the same tables the handlers match (loaded on first use); a touch-only device says so. */
export function HelpDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const [lettersOn] = useShortcuts();
  const mac = useIsMac() ?? false;
  // Touch-only: no hover and a coarse pointer (a phone or tablet with no keyboard or mouse attached).
  const touchOnly = useMediaQuery("(hover: none) and (pointer: coarse)");
  // The sidebar (and the tablet rail) has Jump to from 640px (AppShell); phones don't.
  const jumpButton = useMediaQuery("(min-width: 640px)");
  return <ShortcutHelp open={open} onOpenChange={onOpenChange} groups={SHORTCUT_GROUPS} mac={mac} lettersOn={lettersOn} touchOnly={touchOnly} jumpButton={jumpButton} />;
}
