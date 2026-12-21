package com.qualityspend.app.core.auth

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GoogleRejectionTest {
    @Test fun reauthFailureIsARejection() {
        // What a Play install signed by a key missing from Firebase got back (Pixel 9, Play services 26.49).
        assertTrue(FirebaseAuthGateway.isGoogleRejection("[16] Account reauth failed."))
        assertTrue(FirebaseAuthGateway.isGoogleRejection("Account reauth failed"))
    }

    @Test fun userCancelStaysSilent() {
        assertFalse(FirebaseAuthGateway.isGoogleRejection("activity is cancelled by the user."))
        assertFalse(FirebaseAuthGateway.isGoogleRejection(null))
    }
}
