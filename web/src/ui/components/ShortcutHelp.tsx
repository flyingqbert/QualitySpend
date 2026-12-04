import { capText, type ShortcutGroup } from "../keys";
import { InfoNote } from "./InfoNote";
import { Kbd } from "./Kbd";
import { Sheet } from "./Sheet";
import styles from "./ShortcutHelp.module.css";

export interface ShortcutHelpProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** The shortcut tables the handlers match against (`SHORTCUT_GROUPS`), so the list can't drift from the keys. */
  groups: readonly ShortcutGroup[];
  /** ⌘ on a Mac, Ctrl elsewhere. */
  mac: boolean;
  /** Accounts › Keyboard shortcuts: when off, a note says the single keys are off until it's turned back on. */
  lettersOn: boolean;
  /**
   * A touch-only device (no hover, coarse pointer): a note says these need a keyboard; with [jumpButton] (the sidebar
   * or rail, from 640px) it adds that Jump to opens the palette without one. Every row stays: below 640px nothing but a
   * keyboard opens this help, so Cmd/Ctrl+K works for whoever is reading it.
   */
  touchOnly?: boolean;
  jumpButton?: boolean;
}

export const SHORTCUT_HELP_TOUCH_NOTE = "These need a keyboard.";
export const SHORTCUT_HELP_TOUCH_JUMP_NOTE = "These need a keyboard. Without one, Jump to in the sidebar opens the same list.";

/**
 * `?` (PLAN §2, §5 `ShortcutHelp`): every shortcut, by screen, in one dialog (a bottom sheet on phones). A chord's caps
 * sit side by side ("⌘ K"); two keys for a pair of actions ("J K") read as one row.
 */
export function ShortcutHelp({ open, onOpenChange, groups, mac, lettersOn, touchOnly = false, jumpButton = false }: ShortcutHelpProps) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange} title="Keyboard shortcuts" subtitle="Single keys work when a row or the details pane has focus, never while you're typing." scrollFocusable>
      {touchOnly ? <InfoNote icon="Devices">{jumpButton ? SHORTCUT_HELP_TOUCH_JUMP_NOTE : SHORTCUT_HELP_TOUCH_NOTE}</InfoNote> : null}
      {lettersOn ? null : <InfoNote icon="Settings">Single-key shortcuts are off. Turn them on in Accounts › Keyboard shortcuts.</InfoNote>}
      {groups.map((g) => (
        <section key={g.title} className={styles.group} aria-label={g.title}>
          <h3 className={styles.title}>{g.title}</h3>
          <dl className={styles.keys}>
            {g.shortcuts.map((s) => (
              <div key={s.label} className={styles.row}>
                <dt className={styles.caps}>
                  {s.caps.map((c) => (
                    <Kbd key={c} announce>
                      {capText(c, mac)}
                    </Kbd>
                  ))}
                </dt>
                <dd className={styles.what}>{s.label}</dd>
              </div>
            ))}
          </dl>
        </section>
      ))}
    </Sheet>
  );
}
