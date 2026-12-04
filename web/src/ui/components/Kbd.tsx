import styles from "./Kbd.module.css";

/**
 * A keyboard-shortcut hint ("J", "⌘K"). Hidden from assistive tech by default: shortcuts are announced once in the
 * shortcut help, not on every control. Pass `announce` where the key itself is the content.
 */
export function Kbd({ children, announce = false }: { children: string; announce?: boolean }) {
  return (
    <kbd className={styles.kbd} data-kbd="" aria-hidden={announce ? undefined : true}>
      {children}
    </kbd>
  );
}
