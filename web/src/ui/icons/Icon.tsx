import type { SVGProps } from "react";
import { ICON_PATHS, type IconName } from "./paths";

export type { IconName };

export interface IconProps extends Omit<SVGProps<SVGSVGElement>, "children"> {
  name: IconName;
  /** Rendered size in px (or any CSS length); defaults to 1.25em so icons scale with text. */
  size?: number | string;
  /**
   * Icons are decorative (aria-hidden) unless they're the only label of something; then pass `label`.
   * Icon-only controls should label the control instead (IconButton's `label`).
   */
  label?: string;
}

/** One of Android's QsIcons as inline SVG: stroke-only, `currentColor`, 24×24 viewBox. */
export function Icon({ name, size = "1.25em", label, ...rest }: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      width={size}
      height={size}
      fill="none"
      stroke="currentColor"
      strokeWidth={1.75}
      strokeLinecap="round"
      strokeLinejoin="round"
      focusable="false"
      {...(label ? { role: "img", "aria-label": label } : { "aria-hidden": true })}
      {...rest}
    >
      {ICON_PATHS[name].map((d) => (
        <path key={d} d={d} />
      ))}
    </svg>
  );
}
