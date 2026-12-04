export const QS_ICONS_KT: string;
export function parseQsIcons(source?: string): Record<string, string[]>;
export function renderIconsModule(icons: Record<string, string[]>): string;
export function renderSvg(paths: string[]): string;
