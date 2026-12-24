package com.qualityspend.app.snapshots

import androidx.compose.runtime.Composable
import app.cash.paparazzi.DeviceConfig
import com.qualityspend.app.feature.welcome.WelcomeGuide
import com.qualityspend.shared.display.WelcomePlatform
import com.qualityspend.shared.display.welcomePages
import com.qualityspend.shared.model.PermissionStatus
import org.junit.Rule
import org.junit.Test

/** Getting started (design/onboarding/plan.md §8): every page for an owner, the member and invite variants, the alerts page per permission state. */
class WelcomeSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private fun all(name: String, device: DeviceConfig = Phone, content: @Composable () -> Unit) =
        Look.entries.forEach { paparazzi.snap(name, it, device, content) }

    private val owner = welcomePages(canManageBanks = true, canJoinFamily = false, ownerName = null, platform = WelcomePlatform.Phone)

    private fun guide(name: String, page: Int, permission: PermissionStatus? = PermissionStatus.NotAsked, pages: List<com.qualityspend.shared.display.WelcomePage> = owner, device: DeviceConfig = Phone) =
        all(name, device) { SheetFrame { WelcomeGuide(pages, permission, {}, asSheet = false, initialPage = page) } }

    @Test fun ownerPages() = (0..4).forEach { guide("welcome_${it + 1}", it) }

    @Test fun memberFirstPage() =
        guide("welcome_member_1", 0, pages = welcomePages(canManageBanks = false, canJoinFamily = false, ownerName = "Matt", platform = WelcomePlatform.Phone))

    /** An owner alone, who may join someone's family: the invite helper under page 1. */
    @Test fun inviteHelper() =
        guide("welcome_invite_1", 0, pages = welcomePages(canManageBanks = true, canJoinFamily = true, ownerName = null, platform = WelcomePlatform.Phone))

    @Test fun alertsBlocked() = guide("welcome_5_blocked", 4, PermissionStatus.Blocked)

    /** Already on: Done alone, and pages 1–4 show plain Skip (it closes). */
    @Test fun alertsGranted() {
        guide("welcome_5_granted", 4, PermissionStatus.Granted)
        guide("welcome_1_granted", 0, PermissionStatus.Granted)
    }

    /** 360 dp wide: "Skip to alerts" stays on one line beside the title; page 5's buttons stay pinned below the scroll. */
    @Test fun smallPhone() {
        val small = Phone.copy(screenWidth = 990, screenHeight = 1760)
        guide("welcome_small_1", 0, device = small)
        guide("welcome_small_5", 4, device = small)
    }
}
