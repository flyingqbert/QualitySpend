"use client";

import { SHORTCUT_GROUPS } from "@/ui/keys";
import { ShortcutHelp } from "@/ui/components/ShortcutHelp";
import { useShortcuts } from "@/ui/shortcuts";
import { useIsMac } from "./platform";

/** `?`: every shortcut, from the same tables the handlers match (loaded on first use). */
export function HelpDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const [lettersOn] = useShortcuts();
  const mac = useIsMac() ?? false;
  return <ShortcutHelp open={open} onOpenChange={onOpenChange} groups={SHORTCUT_GROUPS} mac={mac} lettersOn={lettersOn} />;
}
