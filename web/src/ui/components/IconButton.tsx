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
