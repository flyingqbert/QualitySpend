"use client";

import { useId, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from "react";
import { parseMoney } from "@/display/money";
import { Icon } from "../icons/Icon";
import styles from "./TextField.module.css";

export interface TextFieldProps extends Omit<InputHTMLAttributes<HTMLInputElement>, "value" | "onChange" | "prefix"> {
  label: string;
  value: string;
  onValueChange: (value: string) => void;
  /** Hide the visible label (it stays the accessible name), e.g. a field inside a sentence. */
  hideLabel?: boolean;
  /** Inside the box, before the text ("$"). */
  prefix?: string;
  /** Right-aligned, tabular figures. */
  numeric?: boolean;
  /** Helper line under the field. */
  description?: string;
  /** Error line: 2px ink border + warning icon in ink (orange is reserved). */
  error?: string;
  /** Next to the label (an ⓘ button). */
  labelAction?: ReactNode;
}

/** Twin of QsTextField: label above, hairline box (2px accent when focused, 2px ink with an error line on error). */
export function TextField({
  label,
  value,
  onValueChange,
  hideLabel,
  prefix,
  numeric,
  description,
  error,
  labelAction,
  id: idProp,
  className,
  ...rest
}: TextFieldProps) {
  const generated = useId();
  const id = idProp ?? generated;
  const describedBy = [description && `${id}-desc`, error && `${id}-err`].filter(Boolean).join(" ") || undefined;
  const labelText = (
    <label htmlFor={id} className={hideLabel ? "visually-hidden" : styles.label}>
      {label}
    </label>
  );
  return (
    <div className={[styles.field, className].filter(Boolean).join(" ")}>
      {labelAction ? (
        <div className={styles.labelRow}>
          {labelText}
          {labelAction}
        </div>
      ) : (
        labelText
      )}
      <div className={[styles.box, error && styles.invalid].filter(Boolean).join(" ")}>
        {prefix ? (
          <span className={styles.prefix} aria-hidden="true">
            {prefix}
          </span>
        ) : null}
        <input
          id={id}
          className={[styles.input, numeric && styles.numeric].filter(Boolean).join(" ")}
          value={value}
          onChange={(e) => onValueChange(e.target.value)}
          aria-invalid={error ? true : undefined}
          aria-describedby={describedBy}
          {...rest}
        />
      </div>
      {description ? (
        <span id={`${id}-desc`} className={styles.description}>
          {description}
        </span>
      ) : null}
      {error ? (
        <span id={`${id}-err`} className={styles.error}>
          <Icon name="Warning" size={14} />
          {error}
        </span>
      ) : null}
    </div>
  );
}

export type MoneyFieldProps = Omit<TextFieldProps, "prefix" | "numeric" | "inputMode" | "type"> & {
  /**
   * The typed amount as integer cents on every change (null while it isn't an amount), parsed exactly like
   * `:shared` Money.parse ("$1,200" → 120000, "12.5" → 1250). Saves send cents, never the text.
   */
  onCentsChange?: (cents: number | null) => void;
};

/** A dollar amount: "$" prefix, decimal keypad, tabular right-aligned figures. Takes and returns the typed text. */
export function MoneyField({ onValueChange, onCentsChange, ...props }: MoneyFieldProps) {
  return (
    <TextField
      {...props}
      onValueChange={(text) => {
        onValueChange(text);
        onCentsChange?.(parseMoney(text));
      }}
      prefix="$"
      numeric
      inputMode="decimal"
      autoComplete="off"
      type="text"
    />
  );
}

export interface TextAreaFieldProps extends Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, "value" | "onChange"> {
  label: string;
  value: string;
  onValueChange: (value: string) => void;
  hideLabel?: boolean;
  description?: string;
}

/** A multi-line TextField (a transaction's note): same box, label and focus state; grows with its rows. */
export function TextAreaField({ label, value, onValueChange, hideLabel, description, id: idProp, className, rows = 3, ...rest }: TextAreaFieldProps) {
  const generated = useId();
  const id = idProp ?? generated;
  return (
    <div className={[styles.field, className].filter(Boolean).join(" ")}>
      <label htmlFor={id} className={hideLabel ? "visually-hidden" : styles.label}>
        {label}
      </label>
      <div className={`${styles.box} ${styles.areaBox}`}>
        <textarea
          id={id}
          className={`${styles.input} ${styles.area}`}
          value={value}
          rows={rows}
          onChange={(e) => onValueChange(e.target.value)}
          aria-describedby={description ? `${id}-desc` : undefined}
          {...rest}
        />
      </div>
      {description ? (
        <span id={`${id}-desc`} className={styles.description}>
          {description}
        </span>
      ) : null}
    </div>
  );
}

export interface SelectFieldProps {
  label: string;
  /** What's chosen ("Household"), or the placeholder ("Choose category") when [placeholder]. */
  value: string;
  placeholder?: boolean;
  onClick: () => void;
  hideLabel?: boolean;
  /** Error line: 2px ink border + warning icon in ink (orange is reserved). */
  error?: string;
  className?: string;
}

/**
 * Twin of QsSelectField: a field-shaped button that opens a picker (a sheet), with a chevron. Its accessible name is
 * "label, value" (Android's contentDescription); the error is its description.
 */
export function SelectField({ label, value, placeholder = false, onClick, hideLabel, error, className }: SelectFieldProps) {
  const id = useId();
  return (
    <div className={[styles.field, className].filter(Boolean).join(" ")}>
      <span id={`${id}-label`} className={hideLabel ? "visually-hidden" : styles.label}>
        {label}
      </span>
      <button
        type="button"
        aria-haspopup="dialog"
        aria-labelledby={`${id}-label ${id}-value`}
        aria-describedby={error ? `${id}-err` : undefined}
        onClick={onClick}
        className={[styles.box, styles.select, error && styles.invalid].filter(Boolean).join(" ")}
      >
        <span id={`${id}-value`} className={[styles.selectValue, placeholder && styles.placeholder].filter(Boolean).join(" ")}>
          {value}
        </span>
        <Icon name="ChevronDown" size={16} className={styles.chevron} />
      </button>
      {error ? (
        <span id={`${id}-err`} className={styles.error}>
          <Icon name="Warning" size={14} />
          {error}
        </span>
      ) : null}
    </div>
  );
}
