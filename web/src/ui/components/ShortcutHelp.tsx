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
}

/**
 * `?` (PLAN §2, §5 `ShortcutHelp`): every shortcut, by screen, in one dialog (a bottom sheet on phones). A chord's caps
 * sit side by side ("⌘ K"); two keys for a pair of actions ("J K") read as one row.
 */
export function ShortcutHelp({ open, onOpenChange, groups, mac, lettersOn }: ShortcutHelpProps) {
  return (
    <Sheet open={open} onOpenChange={onOpenChange} title="Keyboard shortcuts" subtitle="Single keys work when a row or the details pane has focus, never while you're typing." scrollFocusable>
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
