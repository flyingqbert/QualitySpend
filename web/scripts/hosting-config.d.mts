export const PLAID_LINK_SCRIPT: string;
export function inlineScriptHashes(html: string): string[];
export function exportHashes(outDir: string): string[];
export function contentSecurityPolicy(input: { hashes: string[]; authDomain: string | undefined }): string;
interface HeaderRule { source: string; headers: { key: string; value: string }[] }
export function hostingConfig<T extends { hosting: { headers: HeaderRule[] } }>(base: T, csp: string): T;
