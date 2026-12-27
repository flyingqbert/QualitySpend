package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.NotificationEventRow
import com.qualityspend.shared.display.NotificationSettingsDisplay as D
import com.qualityspend.shared.display.PermissionBannerAction
import com.qualityspend.shared.model.NotificationChannelId
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.model.QuietEdge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationSettingsDisplayTest {
    private val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-12")
    private val member = NotificationSettingsRules.defaults(isOwner = false, mutesMonth = "2026-12")
    private val granted = NotificationPermission.Granted

    @Test fun `time labels`() {
        assertEquals("12:00 AM", D.timeLabel("00:00", false))
        assertEquals("12:30 PM", D.timeLabel("12:30", false))
        assertEquals("10:00 PM", D.timeLabel("22:00", false))
        assertEquals("7:00 AM", D.timeLabel("07:00", false))
        assertEquals("07:00", D.timeLabel("07:00", true))
        assertEquals("23:30", D.timeLabel("23:30", true))
    }

    @Test fun `owner defaults`() {
        val c = D.content(owner, granted, is24Hour = false)
        assertNull(c.banner)
        assertEquals(
            listOf(
                NotificationSwitch.OverBudget, NotificationSwitch.Reauth, NotificationSwitch.CreditLimit, NotificationSwitch.LowBalance,
                NotificationSwitch.Upcoming, NotificationSwitch.ReviewDigest,
            ),
            c.events.map { it.switch },
        )
        val rows = c.events.map { assertIs<NotificationEventRow.Toggle>(it) }
        assertEquals(listOf(true, true, true, true, true, false), rows.map { it.checked })
        assertEquals("Over budget", rows[0].title)
        assertEquals("When a category goes over its budget this month.", rows[0].description)
        assertEquals("Daily review reminder", rows[5].accessibilityLabel)
        // The balance alerts (balance-alerts plan §3.3, §5).
        assertEquals("Near credit limit", rows[2].title)
        assertEquals("When a card passes the alert level in its settings.", rows[2].description)
        assertEquals("Near credit limit alerts", rows[2].accessibilityLabel)
        assertEquals("Low balance", rows[3].title)
        assertEquals("When checking or savings drops below its alert level.", rows[3].description)
        assertEquals("Low balance alerts", rows[3].accessibilityLabel)
        assertTrue(c.quietHours.checked)
        assertEquals(listOf("Starts" to "10:00 PM", "Ends" to "7:00 AM"), c.quietHours.times.map { it.title to it.value })
        assertEquals("Starts, 10:00 PM", c.quietHours.times[0].accessibilityLabel)
    }

    @Test fun `member has no re-auth row`() {
        assertTrue(D.content(member, granted, false).events.none { it.switch == NotificationSwitch.Reauth })
        // Members get both balance alerts (their own switches; the levels are the owner's).
        assertEquals(
            listOf(NotificationSwitch.OverBudget, NotificationSwitch.CreditLimit, NotificationSwitch.LowBalance, NotificationSwitch.Upcoming, NotificationSwitch.ReviewDigest),
            D.content(member, granted, false).events.map { it.switch },
        )
    }

    @Test fun `quiet hours off hides the times`() {
        assertTrue(D.content(owner.copy(quietHoursEnabled = false), granted, false).quietHours.times.isEmpty())
    }

    @Test fun banners() {
        assertNull(D.banner(granted))
        val ask = D.banner(NotificationPermission(PermissionStatus.NotAsked))!!
        assertEquals("Turn on notifications" to PermissionBannerAction.Request, ask.title to ask.action)
        assertEquals("Turn on", ask.actionLabel)
        assertEquals(ask, D.banner(NotificationPermission(PermissionStatus.CanAskAgain)))
        val blocked = D.banner(NotificationPermission(PermissionStatus.Blocked))!!
        assertEquals("Notifications are off" to PermissionBannerAction.OpenSettings, blocked.title to blocked.action)
        assertEquals("Alerts arrive quietly", D.banner(NotificationPermission(PermissionStatus.Quiet))!!.title)
    }

    @Test fun `a channel off in the phone's settings`() {
        val p = NotificationPermission(PermissionStatus.Granted, setOf(NotificationChannelId.OverBudget, NotificationChannelId.BankSoon))
        val c = D.content(owner, p, false)
        val off = assertIs<NotificationEventRow.ChannelOff>(c.events[0])
        assertEquals(NotificationChannelId.OverBudget, off.channel)
        assertEquals("Off in this phone's settings" to "Off", off.subtitle to off.trailing)
        assertEquals("Over budget alerts, off in this phone's settings", off.accessibilityLabel)
        val bank = assertIs<NotificationEventRow.Toggle>(c.events[1])
        assertEquals("\"Bank needs re-auth soon\" is off in this phone's settings.", bank.description)
        val both = NotificationPermission(PermissionStatus.Granted, setOf(NotificationChannelId.BankSoon, NotificationChannelId.BankStopped))
        assertIs<NotificationEventRow.ChannelOff>(D.content(owner, both, false).events[1])
    }

    @Test fun `sheet states`() {
        assertTrue(D.sheet(Loadable(loading = true), granted, false).loading)
        assertTrue(D.sheet(Loadable(), granted, false).loading)
        val err = D.sheet(Loadable(error = AppError.Offline), granted, false)
        assertEquals(AppError.Offline.readMessage, err.error)
        val stale = D.sheet(Loadable(owner, error = AppError.Offline), granted, false)
        assertEquals(AppError.Offline.readMessage, stale.staleError)
        assertTrue(stale.content != null)
    }

    @Test fun `time list has 48 options and blocks the other edge`() {
        val start = D.timeList(owner, QuietEdge.Start, false)
        assertEquals("Quiet hours start", start.title)
        assertEquals(48, start.options.size)
        assertEquals("12:00 AM", start.options.first().name)
        assertEquals("11:30 PM", start.options.last().name)
        assertEquals(listOf("22:00"), start.options.filter { it.selected }.map { it.id })
        assertEquals(44, start.selectedIndex)
        val end = start.options.single { !it.enabled }
        assertEquals("07:00" to "Quiet hours end then", end.id to end.subtitle)
        val endList = D.timeList(owner, QuietEdge.End, true)
        assertEquals("Quiet hours end", endList.title)
        assertEquals("22:00" to "Quiet hours start then", endList.options.single { !it.enabled }.let { it.name to it.subtitle })
    }

    @Test fun `entry row trailing`() {
        assertEquals("Off", D.entryTrailing(owner, NotificationPermission(PermissionStatus.NotAsked)))
        assertEquals("Off", D.entryTrailing(null, NotificationPermission(PermissionStatus.Blocked)))
        assertEquals("Off", D.entryTrailing(owner, NotificationPermission(PermissionStatus.CanAskAgain)))
        assertNull(D.entryTrailing(owner, granted))
        assertNull(D.entryTrailing(null, granted))
        assertNull(D.entryTrailing(owner, NotificationPermission(PermissionStatus.Quiet)))
        val allOff = owner.copy(
            overBudgetEnabled = false, reauthEnabled = false, upcomingEnabled = false, reviewDigestEnabled = false,
            creditLimitEnabled = false, lowBalanceEnabled = false,
        )
        assertEquals("Off", D.entryTrailing(allOff, granted))
        // Quiet hours isn't an event: on alone still means nothing arrives.
        assertEquals("Off", D.entryTrailing(allOff.copy(quietHoursEnabled = true), granted))
        val onlyOverBudget = allOff.copy(overBudgetEnabled = true)
        assertEquals("Off", D.entryTrailing(onlyOverBudget, NotificationPermission(PermissionStatus.Granted, setOf(NotificationChannelId.OverBudget))))
        assertNull(D.entryTrailing(onlyOverBudget, granted))
    }

    @Test fun `a balance alert channel off in the phone's settings`() {
        val p = NotificationPermission(PermissionStatus.Granted, setOf(NotificationChannelId.LowBalance))
        val row = D.content(owner, p, false).events.single { it.switch == NotificationSwitch.LowBalance }
        val off = assertIs<NotificationEventRow.ChannelOff>(row)
        assertEquals(NotificationChannelId.LowBalance, off.channel)
        assertEquals("Low balance alerts, off in this phone's settings", off.accessibilityLabel)
        assertEquals("low_balance", NotificationChannelId.LowBalance.id)
        assertEquals("credit_limit", NotificationChannelId.CreditLimit.id)
    }
}
