package com.qualityspend.shared.web

import com.qualityspend.shared.display.DevOptionsText
import com.qualityspend.shared.display.DevOptionsUnlock
import com.qualityspend.shared.display.ShellSheet
import com.qualityspend.shared.display.ShellSheetOrder
import com.qualityspend.shared.display.TransactionRowModel
import com.qualityspend.shared.display.WelcomeFinish
import com.qualityspend.shared.display.WelcomeGuideExample
import com.qualityspend.shared.display.WelcomeSeen
import com.qualityspend.shared.display.WelcomePage
import com.qualityspend.shared.display.WelcomePlatform
import com.qualityspend.shared.display.WelcomeSkip
import com.qualityspend.shared.display.WelcomeText
import com.qualityspend.shared.display.welcomeDue
import com.qualityspend.shared.display.welcomeFinish
import com.qualityspend.shared.display.welcomePages
import com.qualityspend.shared.display.welcomeSkip
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.PermissionStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Getting started's golden file (`web/test/golden/welcome.json`, design/onboarding/plan.md §4): every [WelcomeText]
 * string, the pages per role × platform, the last page's footer per permission state, the header's Skip per page ×
 * permission, `welcomeDue` cases, the shell order, and Developer options' 7-tap opt-in. The web port is tested word for
 * word against it.
 */
internal object WelcomeGolden {
    fun files(): Map<String, String> = linkedMapOf("web/test/golden/welcome.json" to pretty(build()))

    private fun platformName(p: WelcomePlatform) = p.name.lowercase()

    fun build(): JsonObject = buildJsonObject {
        putJsonObject("guides") {
            put("bills", Me.GUIDE_BILLS); put("welcome", Me.GUIDE_WELCOME); put("welcomeWeb", Me.GUIDE_WELCOME_WEB)
        }
        putJsonObject("text") {
            put("title", WelcomeText.TITLE); put("accountsRow", WelcomeText.ACCOUNTS_ROW)
            put("skipToAlerts", WelcomeText.SKIP_TO_ALERTS); put("skip", WelcomeText.SKIP); put("skipSpoken", WelcomeText.SKIP_SPOKEN)
            put("close", WelcomeText.CLOSE); put("closeSpoken", WelcomeText.CLOSE_SPOKEN)
            put("back", WelcomeText.BACK); put("next", WelcomeText.NEXT); put("gotIt", WelcomeText.GOT_IT)
            put("turnOn", WelcomeText.TURN_ON); put("turnOnAlerts", WelcomeText.TURN_ON_ALERTS); put("openSettings", WelcomeText.OPEN_SETTINGS)
            put("notNow", WelcomeText.NOT_NOW); put("done", WelcomeText.DONE)
            put("notificationsOn", WelcomeText.permissionResult(true)); put("notificationsOff", WelcomeText.permissionResult(false))
        }
        putJsonArray("pages") {
            val roles = listOf(
                Triple("owner", true, false), Triple("owner who may join", true, true), Triple("member", false, false),
            )
            for (platform in WelcomePlatform.entries) for ((role, banks, join) in roles) {
                add(buildJsonObject {
                    put("platform", platformName(platform)); put("role", role); put("canManageBanks", banks); put("canJoinFamily", join)
                    put("ownerName", if (banks) null else "Matt")
                    put("pages", buildJsonArray { welcomePages(banks, join, if (banks) null else "Matt", platform).forEach { add(page(it)) } })
                })
            }
            add(buildJsonObject {
                put("platform", "phone"); put("role", "member, no owner name"); put("canManageBanks", false); put("canJoinFamily", false)
                put("ownerName", JsonNull)
                put("pages", buildJsonArray { welcomePages(false, false, null, WelcomePlatform.Phone).forEach { add(page(it)) } })
            })
        }
        val permissions = listOf<PermissionStatus?>(null) + PermissionStatus.entries
        putJsonArray("finish") {
            for (platform in WelcomePlatform.entries) for (p in permissions) {
                add(buildJsonObject { put("platform", platformName(platform)); put("permission", p?.name); put("finish", finish(welcomeFinish(p, platform))) })
            }
        }
        putJsonArray("skip") {
            for (platform in WelcomePlatform.entries) for (p in permissions) for (page in 0 until platform.pageCount) {
                add(buildJsonObject {
                    put("platform", platformName(platform)); put("permission", p?.name); put("page", page)
                    put("skip", welcomeSkip(page, p, platform)?.let(::skip) ?: JsonNull)
                })
            }
        }
        putJsonArray("due") {
            val seens: List<List<String>?> = listOf(null, emptyList(), listOf("bills", "something_new"), listOf("welcome"), listOf("welcome_web"))
            val pendings: List<Set<String>> = listOf(emptySet(), setOf("welcome"), setOf("welcome_web"))
            for (platform in WelcomePlatform.entries) for (seen in seens) for (pending in pendings) for (busy in listOf(false, true)) {
                add(buildJsonObject {
                    put("platform", platformName(platform))
                    put("seenGuides", seen?.let { l -> buildJsonArray { l.forEach { add(it) } } } ?: JsonNull)
                    put("pending", buildJsonArray { pending.forEach { add(it) } }); put("shellBusy", busy)
                    put("due", welcomeDue(Me("u", null, null, "d", seenGuides = seen), platform, pending, busy))
                })
            }
            add(buildJsonObject { put("platform", "phone"); put("meLoaded", false); put("due", welcomeDue(null, WelcomePlatform.Phone, emptySet(), false)) })
        }
        putJsonObject("shell") {
            put("order", buildJsonArray { ShellSheetOrder.order.forEach { add(it.name) } })
            val none = emptySet<ShellSheet>()
            val cases: List<Triple<Set<ShellSheet>, Set<ShellSheet>, String>> = listOf(
                Triple(none, none, "nothing else"),
                Triple(setOf(ShellSheet.JoinFamily), none, "join waiting"),
                Triple(setOf(ShellSheet.BillsGuide), none, "bills guide waiting"),
                Triple(none, setOf(ShellSheet.NotificationRoute), "run started from a notification"),
                Triple(none, setOf(ShellSheet.Reauth), "run went through re-auth"),
            )
            put("welcomeBlocked", buildJsonArray {
                cases.forEach { (busy, run, name) ->
                    add(buildJsonObject {
                        put("case", name)
                        put("busy", buildJsonArray { busy.forEach { add(it.name) } }); put("thisRun", buildJsonArray { run.forEach { add(it.name) } })
                        put("blocked", ShellSheetOrder.blocks(ShellSheet.Welcome, busy, run))
                    })
                }
            })
        }
        putJsonObject("devOptions") {
            put("taps", DevOptionsUnlock.TAPS); put("maxGapMillis", DevOptionsUnlock.MAX_GAP_MILLIS); put("countdownFrom", DevOptionsUnlock.COUNTDOWN_FROM)
            put("title", DevOptionsText.TITLE); put("walkthroughs", DevOptionsText.WALKTHROUGHS); put("showWelcome", DevOptionsText.SHOW_WELCOME)
            put("showBillsGuide", DevOptionsText.SHOW_BILLS_GUIDE); put("walkthroughsHelper", DevOptionsText.WALKTHROUGHS_HELPER)
            put("debugBuild", DevOptionsText.DEBUG_BUILD); put("showSwitch", DevOptionsText.SHOW_SWITCH)
            put("turnedOn", DevOptionsText.TURNED_ON); put("alreadyOn", DevOptionsText.ALREADY_ON)
            // One run of taps at these times (ms): six 2 s apart, a 2.1 s gap that restarts, then seven quick ones.
            val times = (0 until 6).map { it * 2_000L } + listOf(12_100L) + (1..6).map { 12_100L + it * 500L }
            var u = DevOptionsUnlock()
            put("tapRun", buildJsonArray {
                times.forEach { t ->
                    val r = u.tap(t, alreadyOn = false)
                    add(buildJsonObject { put("at", t); put("count", r.next.taps); put("snackbar", r.snackbar); put("turnOn", r.turnOn) })
                    u = r.next
                }
            })
            put("tapWhenOn", DevOptionsUnlock().tap(0, alreadyOn = true).snackbar)
            put("moreTaps", buildJsonArray { (1..6).forEach { add(buildJsonObject { put("left", it); put("text", DevOptionsText.moreTaps(it)) }) } })
            put("visibility", buildJsonArray {
                for (debug in listOf(false, true)) for (optedIn in listOf(false, true)) add(buildJsonObject {
                    put("debugBuild", debug); put("optedIn", optedIn)
                    put("visible", DevOptionsUnlock.visible(debug, optedIn)); put("showsSwitch", DevOptionsUnlock.showsSwitch(debug))
                })
            })
        }
        putJsonObject("seen") {
            val flags = listOf(false, true)
            put("onPage", buildJsonArray {
                for (platform in WelcomePlatform.entries) for (page in 0 until platform.pageCount) for (written in flags) for (replay in flags) add(buildJsonObject {
                    put("platform", platformName(platform)); put("page", page); put("alreadyWritten", written); put("replay", replay)
                    put("writes", WelcomeSeen.writesOnPage(page, platform, written, replay))
                })
            })
            put("onLeave", buildJsonArray {
                for (written in flags) for (replay in flags) add(buildJsonObject {
                    put("alreadyWritten", written); put("replay", replay); put("writes", WelcomeSeen.writesOnLeave(written, replay))
                })
            })
        }
        putJsonObject("example") {
            val e = WelcomeGuideExample
            put("bankName", e.BANK_NAME)
            put("justIn", buildJsonArray { e.justIn.forEach { add(row(it)) } })
            put("toReview", row(e.toReview))
            put("categories", buildJsonArray { e.categories.forEach { add(it) } })
            put("picked", e.PICKED); put("markReviewed", e.MARK_REVIEWED)
            put("rule", buildJsonObject { put("number", e.rule.number); put("condition", e.rule.condition); put("categoryName", e.rule.categoryName) })
            put("filed", row(e.filed))
            put("budgets", buildJsonArray {
                e.budgets.forEach { b ->
                    add(buildJsonObject {
                        put("name", b.categoryName); put("spent", b.spent); put("ofBudget", b.ofBudget); put("status", b.status)
                        put("over", b.over); put("percent", b.percent)
                    })
                }
            })
            put("bill", buildJsonObject { put("name", e.bill.name); put("amount", e.bill.amount); put("payee", e.bill.payee); put("paid", e.bill.paid) })
        }
    }

    private fun row(r: TransactionRowModel) = buildJsonObject {
        put("id", r.id); put("merchant", r.merchant); put("amount", r.amount); put("category", r.category)
        put("uncategorized", r.uncategorized); put("needsReview", r.needsReview)
    }

    private fun page(p: WelcomePage) = buildJsonObject { put("kind", p.kind.name); put("title", p.title); put("text", p.text); put("helper", p.helper) }

    private fun finish(f: WelcomeFinish) = buildJsonObject {
        put("note", f.note); put("primary", f.primary); put("action", f.action.name); put("secondary", f.secondary)
    }

    private fun skip(s: WelcomeSkip) = buildJsonObject { put("label", s.label); put("spokenLabel", s.spokenLabel); put("jumpToPage", s.jumpToPage) }

    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
