/**
 * The Terms and Privacy Policy pages. Until both exist (deploy/PLAN.md, decision 8), Sign in hides its
 * "By continuing you agree…" line. Mirrors `:shared` core/Legal.kt: set both places together.
 */
export const LEGAL: { termsUrl: string | null; privacyUrl: string | null } = { termsUrl: null, privacyUrl: null };

export const showAgreement = (legal = LEGAL): boolean => legal.termsUrl !== null && legal.privacyUrl !== null;
