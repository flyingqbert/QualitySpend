package com.qualityspend.shared

import com.qualityspend.shared.display.DevOptionsText
import com.qualityspend.shared.display.DevOptionsUnlock
import com.qualityspend.shared.display.ShellSheet
import com.qualityspend.shared.display.ShellSheetOrder
import com.qualityspend.shared.display.WelcomeFinish
import com.qualityspend.shared.display.WelcomeFinishAction
import com.qualityspend.shared.display.WelcomeGuideExample
import com.qualityspend.shared.display.WelcomePageKind
import com.qualityspend.shared.display.WelcomePlatform
import com.qualityspend.shared.display.WelcomeSeen
import com.qualityspend.shared.display.WelcomeSkip
import com.qualityspend.shared.display.WelcomeText
import com.qualityspend.shared.display.welcomeDue
import com.qualityspend.shared.display.welcomeFinish
import com.qualityspend.shared.display.welcomePages
import com.qualityspend.shared.display.welcomeSkip
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.model.IosAuthorization
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.PermissionInputs
import com.qualityspend.shared.model.PermissionStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/onboarding/plan.md §1.1–1.4, §2.2, §2.2.1, §4, §9. */
class WelcomeGuideTest {
    private val phone = WelcomePlatform.Phone
    private val web = WelcomePlatform.Web
    private fun me(seen: List<String>?) = Me("u", null, null, "d", seenGuides = seen)

    // ---------- welcomeDue (§1.1)

    @Test fun `due only with a seenGuides list that lacks it`() {
        assertFalse(welcomeDue(null, phone, emptySet(), false)) // me not loaded
        assertFalse(welcomeDue(me(null), phone, emptySet(), false)) // older server
        assertTrue(welcomeDue(me(emptyList()), phone, emptySet(), false))
        assertTrue(welcomeDue(me(listOf("bills", "something_new")), phone, emptySet(), false)) // unknown ignored
        assertFalse(welcomeDue(me(listOf("welcome")), phone, emptySet(), false))
    }

    @Test fun `a phone finish covers the web, a web finish doesn't cover the phone`() {
        assertTrue(welcomeDue(me(listOf("welcome_web")), phone, emptySet(), false))
        assertFalse(welcomeDue(me(listOf("welcome_web")), web, emptySet(), false))
        assertFalse(welcomeDue(me(listOf("welcome")), web, emptySet(), false))
        assertTrue(welcomeDue(me(listOf("bills")), web, emptySet(), false))
    }

    @Test fun `pending locally or a busy shell keeps it closed`() {
        assertFalse(welcomeDue(me(emptyList()), phone, setOf("welcome"), false))
        assertTrue(welcomeDue(me(emptyList()), phone, setOf("bills"), false))
        assertFalse(welcomeDue(me(emptyList()), web, setOf("welcome_web"), false))
        assertFalse(welcomeDue(me(emptyList()), phone, emptySet(), shellBusy = true))
    }

    // ---------- ShellSheetOrder (§1.4)

    @Test fun `shell order`() {
        val welcome = ShellSheet.Welcome
        assertEquals(listOf(ShellSheet.NotificationRoute, ShellSheet.Reauth, ShellSheet.JoinFamily, welcome, ShellSheet.BillsGuide), ShellSheetOrder.order)
        assertFalse(ShellSheetOrder.blocks(welcome, emptySet()))
        assertTrue(ShellSheetOrder.blocks(welcome, setOf(ShellSheet.JoinFamily)))
        assertTrue(ShellSheetOrder.blocks(welcome, setOf(ShellSheet.Reauth)))
        assertFalse(ShellSheetOrder.blocks(welcome, setOf(ShellSheet.BillsGuide)))
        assertTrue(ShellSheetOrder.blocks(ShellSheet.BillsGuide, setOf(welcome)))
        // A run that started from a notification tap, or went through re-auth, skips it until the next plain start.
        assertTrue(ShellSheetOrder.blocks(welcome, emptySet(), thisRun = setOf(ShellSheet.NotificationRoute)))
        assertTrue(ShellSheetOrder.blocks(welcome, emptySet(), thisRun = setOf(ShellSheet.Reauth)))
        assertFalse(ShellSheetOrder.blocks(welcome, emptySet(), thisRun = setOf(ShellSheet.JoinFamily)))
        assertFalse(ShellSheetOrder.blocks(ShellSheet.BillsGuide, emptySet(), thisRun = setOf(ShellSheet.NotificationRoute)))

        assertEquals(ShellSheet.JoinFamily, ShellSheetOrder.next(null, setOf(welcome, ShellSheet.JoinFamily)))
        assertNull(ShellSheetOrder.next(ShellSheet.JoinFamily, setOf(welcome)))
        assertEquals(welcome, ShellSheetOrder.next(null, setOf(welcome, ShellSheet.BillsGuide)))
        assertEquals(ShellSheet.BillsGuide, ShellSheetOrder.next(null, setOf(welcome, ShellSheet.BillsGuide), thisRun = setOf(ShellSheet.NotificationRoute)))
    }

    // ---------- Pages (§1.2, §4)

    @Test fun `owner pages on a phone`() {
        val pages = welcomePages(canManageBanks = true, canJoinFamily = false, ownerName = null, platform = phone)
        assertEquals(WelcomePageKind.entries, pages.map { it.kind })
        assertEquals(
            listOf("Link your bank once", "Review in three taps", "Rules do the rest", "Budgets and bills", "Get alerts"),
            pages.map { it.title },
        )
        assertNull(pages[0].helper)
        assertEquals("A suggestion confirms in one tap.", pages[1].helper)
        assertNull(pages[3].helper)
        assertEquals(WelcomeText.ALERTS_TEXT_OWNER, pages[4].text)
        assertEquals("Change them any time in Accounts › Notifications.", pages[4].helper)
    }

    @Test fun `an owner who may join gets the invite helper`() {
        val pages = welcomePages(canManageBanks = true, canJoinFamily = true, ownerName = null, platform = phone)
        assertEquals("Joining someone's family? Tap Have an invite code? on Overview.", pages[0].helper)
    }

    @Test fun `member pages`() {
        val pages = welcomePages(canManageBanks = false, canJoinFamily = false, ownerName = "Matt", platform = phone)
        assertEquals("Matt links the banks", pages[0].title)
        assertEquals(WelcomeText.MEMBER_BANK_TEXT, pages[0].text)
        assertNull(pages[0].helper)
        assertEquals(WelcomeText.ALERTS_TEXT_MEMBER, pages[4].text)
        assertFalse(pages[4].text.contains("sign in"))
        assertEquals("The family owner links the banks", welcomePages(false, false, " ", phone)[0].title)
        assertEquals("The family owner links the banks", welcomePages(false, false, null, phone)[0].title)
    }

    @Test fun `the web gets four pages and no alerts`() {
        val pages = welcomePages(canManageBanks = true, canJoinFamily = false, ownerName = null, platform = web)
        assertEquals(4, pages.size)
        assertEquals(web.pageCount, pages.size)
        assertEquals(WelcomePageKind.BudgetsAndBills, pages.last().kind)
        assertEquals("Alerts come through the phone app.", pages.last().helper)
        assertEquals(5, welcomePages(true, false, null, phone).size)
    }

    // ---------- Skip (§0, §2.1)

    @Test fun `skip to alerts on pages 1 to 4, close on the last`() {
        for (page in 0..3) {
            assertEquals(WelcomeSkip("Skip to alerts", "Skip to alerts", 4), welcomeSkip(page, PermissionStatus.NotAsked, phone))
            assertEquals(WelcomeSkip("Skip to alerts", "Skip to alerts", 4), welcomeSkip(page, null, phone))
            assertEquals(WelcomeSkip("Skip to alerts", "Skip to alerts", 4), welcomeSkip(page, PermissionStatus.Blocked, phone))
            assertEquals(WelcomeSkip("Skip", "Skip getting started", null), welcomeSkip(page, PermissionStatus.Granted, phone))
        }
        assertNull(welcomeSkip(4, PermissionStatus.NotAsked, phone))
        assertNull(welcomeSkip(4, PermissionStatus.Granted, phone))
        for (page in 0..2) assertEquals(WelcomeSkip("Skip", "Skip getting started", null), welcomeSkip(page, null, web))
        assertNull(welcomeSkip(3, null, web))
    }

    // ---------- Finish (§2.2)

    @Test fun `the last page's footer per permission state`() {
        val ask = WelcomeFinish(null, "Turn on notifications", WelcomeFinishAction.RequestPermission, "Not now")
        assertEquals(ask, welcomeFinish(PermissionStatus.NotAsked))
        assertEquals(ask, welcomeFinish(PermissionStatus.CanAskAgain))
        assertEquals(
            WelcomeFinish("Notifications are off for QualitySpend in this phone's settings.", "Open settings", WelcomeFinishAction.OpenSettings, "Not now"),
            welcomeFinish(PermissionStatus.Blocked),
        )
        assertEquals(
            WelcomeFinish("Alerts arrive quietly right now.", "Turn on alerts", WelcomeFinishAction.RequestPermission, "Not now"),
            welcomeFinish(PermissionStatus.Quiet),
        )
        assertEquals(WelcomeFinish("Notifications are already on.", "Done", WelcomeFinishAction.Close, null), welcomeFinish(PermissionStatus.Granted))
        assertEquals(WelcomeFinish(null, "Got it", WelcomeFinishAction.Close, null), welcomeFinish(PermissionStatus.NotAsked, web))
        assertEquals("Notifications are on. Change them in Accounts.", WelcomeText.permissionResult(true))
        assertEquals("Notifications are off. Turn them on in Accounts.", WelcomeText.permissionResult(false))
    }

    // ---------- Seen (§1.3)

    @Test fun `seen is written once, at the last page or the first way out, and never on a replay`() {
        assertFalse(WelcomeSeen.writesOnPage(3, phone, alreadyWritten = false, replay = false))
        assertTrue(WelcomeSeen.writesOnPage(4, phone, alreadyWritten = false, replay = false))
        assertTrue(WelcomeSeen.writesOnPage(3, web, alreadyWritten = false, replay = false))
        assertFalse(WelcomeSeen.writesOnPage(4, phone, alreadyWritten = true, replay = false))
        assertFalse(WelcomeSeen.writesOnPage(4, phone, alreadyWritten = false, replay = true))
        assertTrue(WelcomeSeen.writesOnLeave(alreadyWritten = false, replay = false))
        assertFalse(WelcomeSeen.writesOnLeave(alreadyWritten = true, replay = false))
        assertFalse(WelcomeSeen.writesOnLeave(alreadyWritten = false, replay = true))
    }

    // ---------- Example data (§2.1, §5)

    @Test fun `example data is made up and under budget`() {
        assertEquals("Example Credit Union", WelcomeGuideExample.BANK_NAME)
        assertEquals("$84.12", WelcomeGuideExample.toReview.amount)
        assertTrue(WelcomeGuideExample.toReview.needsReview)
        assertFalse(WelcomeGuideExample.filed.needsReview)
        assertEquals("Groceries", WelcomeGuideExample.filed.category)
        assertEquals("Merchant contains “HY-VEE”", WelcomeGuideExample.rule.condition)
        assertTrue(WelcomeGuideExample.budgets.none { it.over })
        assertEquals(listOf("$412", "$96"), WelcomeGuideExample.budgets.map { it.spent.substringBefore(".") })
        assertEquals("Internet", WelcomeGuideExample.bill.name)
        assertTrue(WelcomeGuideExample.alert.title.startsWith("Dining out is over by"))
    }

    // ---------- NotificationPermission.from (§2.2.1, one assertion per row)

    @Test fun `permission mapping per the onboarding table`() {
        fun android(sdk: Int, granted: Boolean, rationale: Boolean = false, requested: Boolean = false, app: Boolean = true) =
            NotificationPermission.from(PermissionInputs.Android(sdk, granted, rationale, requested, app)).status
        fun ios(s: IosAuthorization) = NotificationPermission.from(PermissionInputs.Ios(s, alertsEnabled = true)).status
        assertEquals(PermissionStatus.Granted, android(32, granted = false)) // < 13, enabled
        assertEquals(PermissionStatus.Blocked, android(32, granted = false, app = false)) // < 13, off in settings
        assertEquals(PermissionStatus.Granted, android(33, granted = true))
        assertEquals(PermissionStatus.NotAsked, android(33, granted = false))
        assertEquals(PermissionStatus.CanAskAgain, android(33, granted = false, rationale = true, requested = true))
        assertEquals(PermissionStatus.Blocked, android(33, granted = false, rationale = false, requested = true))
        assertEquals(PermissionStatus.NotAsked, ios(IosAuthorization.NotDetermined))
        assertEquals(PermissionStatus.Quiet, ios(IosAuthorization.Provisional))
        assertEquals(PermissionStatus.Blocked, ios(IosAuthorization.Denied))
        assertEquals(PermissionStatus.Granted, ios(IosAuthorization.Authorized))
        assertEquals(PermissionStatus.Granted, ios(IosAuthorization.Ephemeral))
        // The footer each state leads to: no Turn on button below Android 13 (Done), Open settings when blocked.
        assertEquals("Done", welcomeFinish(android(32, granted = false)).primary)
        assertEquals("Open settings", welcomeFinish(android(32, granted = false, app = false)).primary)
    }

    // ---------- DevOptionsUnlock (§9)

    @Test fun `seven taps within 2 seconds each turn developer options on`() {
        var u = DevOptionsUnlock()
        val said = mutableListOf<String?>()
        repeat(6) { i ->
            val t = u.tap(1_000L + i * 2_000L, alreadyOn = false)
            assertFalse(t.turnOn)
            said += t.snackbar
            u = t.next
        }
        assertEquals(listOf(null, null, null, "3 more taps", "2 more taps", "1 more tap"), said)
        val last = u.tap(1_000L + 6 * 2_000L, alreadyOn = false)
        assertTrue(last.turnOn)
        assertEquals("Developer options are on.", last.snackbar)
        assertEquals(DevOptionsUnlock(), last.next)
    }

    @Test fun `six taps do nothing, a gap restarts the count, leaving resets it`() {
        var u = DevOptionsUnlock()
        repeat(6) { u = u.tap(it * 100L, alreadyOn = false).also { t -> assertFalse(t.turnOn) }.next }
        assertEquals(6, u.taps)
        // 2.1 s later: tap 1 again.
        val restarted = u.tap(500L + 2_100L, alreadyOn = false)
        assertEquals(1, restarted.next.taps)
        assertNull(restarted.snackbar)
        // Leaving Accounts: a fresh counter.
        assertEquals(0, DevOptionsUnlock().taps)
    }

    @Test fun `already on, and debug builds`() {
        val t = DevOptionsUnlock(3, 0L).tap(100L, alreadyOn = true)
        assertEquals(DevOptionsText.ALREADY_ON, t.snackbar)
        assertFalse(t.turnOn)
        assertTrue(DevOptionsUnlock.visible(debugBuild = true, optedIn = false))
        assertTrue(DevOptionsUnlock.visible(debugBuild = false, optedIn = true))
        assertFalse(DevOptionsUnlock.visible(debugBuild = false, optedIn = false))
        assertTrue(DevOptionsUnlock.showsSwitch(debugBuild = false))
        assertFalse(DevOptionsUnlock.showsSwitch(debugBuild = true))
    }

    @Test fun `guide ids`() {
        assertEquals("welcome", Me.GUIDE_WELCOME)
        assertEquals("welcome_web", Me.GUIDE_WELCOME_WEB)
        assertEquals("welcome", phone.guide)
        assertEquals("welcome_web", web.guide)
        assertEquals(FamilyRole.Owner, me(null).role)
    }
}
