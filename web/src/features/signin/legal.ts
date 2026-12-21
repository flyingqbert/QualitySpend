/**
 * The Terms of Use and Privacy Policy pages (src/content/legal/*.md). Sign in shows "By continuing you agree…" with
 * a link to each only while both are set. Mirrors `:shared` core/Legal.kt: set both places together.
 */
export const LEGAL: { termsUrl: string | null; privacyUrl: string | null } = {
  termsUrl: "/terms/",
  privacyUrl: "/privacy/",
};

export const showAgreement = (legal = LEGAL): boolean => legal.termsUrl !== null && legal.privacyUrl !== null;
