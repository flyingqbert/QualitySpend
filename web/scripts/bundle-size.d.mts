export const OVERVIEW_BUDGET_BYTES: number;
export const OVERVIEW_PAGE: string;
export interface AppBuildManifest {
  pages?: Record<string, string[]>;
}
export interface RouteSize {
  page: string;
  route: string;
  files: string[];
  bytes: number;
}
export function layoutsOf(page: string): string[];
export function firstLoadFiles(appManifest: AppBuildManifest, rootMainFiles: string[], page: string): string[];
export function gzipBytes(text: string | Buffer): number;
export function kb(bytes: number): string;
export function measureRoutes(distDir: string, read?: (path: string) => string | Buffer): RouteSize[];
export function checkOverview(routes: RouteSize[], budget?: number): { ok: boolean; message: string };
export const LAZY_MARKERS: { name: string; marker: string; source: string | null }[];
export function eagerLazyCode(distDir: string, route: RouteSize, read?: (path: string) => string | Buffer, markers?: typeof LAZY_MARKERS): string[];
