"use client";

import Link from "next/link";
import type { AnchorHTMLAttributes, ButtonHTMLAttributes } from "react";
import { Icon, type IconName } from "../icons/Icon";
import styles from "./IconButton.module.css";

export interface IconButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "children" | "aria-label"> {
  icon: IconName;
  /** Required: the button's only name ("Close", "Previous month"). */
  label: string;
  outlined?: boolean;
  /** Icon color: ink (default) or muted (close buttons in sheets). */
  tone?: "ink" | "muted" | "accent";
}

/** Twin of Android's QsIconButton: 40px (48px on touch), with the label as its accessible name and tooltip. */
export function IconButton({ icon, label, outlined, tone = "ink", type = "button", className, ...rest }: IconButtonProps) {
  return (
    <button
      type={type}
      aria-label={label}
      title={label}
      className={[styles.iconButton, outlined && styles.outlined, styles[tone], className].filter(Boolean).join(" ")}
      {...rest}
    >
      <Icon name={icon} size={20} />
    </button>
  );
}

export interface IconLinkProps extends Omit<AnchorHTMLAttributes<HTMLAnchorElement>, "children" | "aria-label" | "href"> {
  href: string;
  icon: IconName;
  /** Required: the link's only name ("Manage BCU Visa Signature ••4417 connection"). */
  label: string;
  outlined?: boolean;
  tone?: "ink" | "muted" | "accent";
}

/** An [IconButton] that navigates (a client-side link). */
export function IconLink({ href, icon, label, outlined, tone = "ink", className, ...rest }: IconLinkProps) {
  return (
    <Link href={href} aria-label={label} title={label} className={[styles.iconButton, outlined && styles.outlined, styles[tone], className].filter(Boolean).join(" ")} {...rest}>
      <Icon name={icon} size={20} />
    </Link>
  );
}

export interface PeekButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "children" | "aria-label" | "onClick"> {
  /** True while the group's real amounts show (EyeOff, "Hide …"); false while masked (Eye, "Show …"). */
  peeking: boolean;
  onClick: () => void;
  /** "Show balance for BCU Visa Signature ••4417"; defaults to "Show amounts". */
  showLabel?: string;
  /** "Hide balance for BCU Visa Signature ••4417"; defaults to "Hide amounts". */
  hideLabel?: string;
}

/**
 * Twin of Android's `PeekButton` (Hide balances): a 48px muted Eye beside a masked group's headline amount; while the
 * group peeks it's EyeOff and its label says Hide. Icon and label both change, so the state is never color alone.
 */
export function PeekButton({ peeking, onClick, showLabel = "Show amounts", hideLabel = "Hide amounts", className, ...rest }: PeekButtonProps) {
  return (
    <IconButton
      icon={peeking ? "EyeOff" : "Eye"}
      label={peeking ? hideLabel : showLabel}
      tone="muted"
      onClick={onClick}
      className={[styles.peek, className].filter(Boolean).join(" ")}
      {...rest}
    />
  );
}

/**
 * Where a peek is announced (Android's polite live region): the group's real sentence while it peeks, empty otherwise,
 * so a peek is read once and masking again is silent.
 */
export function PeekAnnouncement({ text }: { text: string | null }) {
  return (
    <span className="visually-hidden" aria-live="polite">
      {text ?? ""}
    </span>
  );
}
