package com.qualityspend.shared.core

/**
 * The Terms and Privacy Policy pages. Until both exist (deploy/PLAN.md, decision 8), Sign in hides its
 * "By continuing you agree to the Terms and Privacy Policy" line. Web keeps the same switch in
 * `web/src/features/signin/legal.ts`: set both places together.
 */
object Legal {
    val termsUrl: String? = null
    val privacyUrl: String? = null

    /** Sign in shows the agreement line only when there is something to agree to. */
    val showAgreement: Boolean get() = termsUrl != null && privacyUrl != null
}
