package com.qualityspend.shared.core

/**
 * The Terms of Use and Privacy Policy pages (Markdown files in web/src/content/legal, hosted on the website). Sign in shows
 * "By continuing you agree…" with a link to each only while both are set. Web keeps the same switch in
 * `web/src/features/signin/legal.ts`: set both places together.
 */
object Legal {
    val termsUrl: String? = "https://qspend.channelqdevelopment.com/terms/"
    val privacyUrl: String? = "https://qspend.channelqdevelopment.com/privacy/"

    /** Sign in shows the agreement line only when there is something to agree to. */
    val showAgreement: Boolean get() = termsUrl != null && privacyUrl != null
}
