import styles from "./Retirement.module.css";

/** A person's color (`QsColors.person(slot)`): violet for position 0, green for 1. Retirement only (CLAUDE.md). */
export function personColor(position: number): string {
  return position === 0 ? "var(--person-1)" : "var(--person-2)";
}

/** The square tying a person's card, chart band and key together (never the only cue: their name is beside it). */
export function PersonSwatch({ position }: { position: number }) {
  return <span className={styles.swatch} style={{ background: personColor(position) }} aria-hidden="true" />;
}
