package com.qualityspend.shared

import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.NotificationSettingsDisplay
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.model.QuietEdge
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.NotificationSettingsApi
import com.qualityspend.shared.repo.NotificationSettingsRepositoryImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationSettingsRepositoryTest {
    private class TestClock(var now: Instant) : AppClock {
        override fun now(): Instant = now
        override fun today(): LocalDate = LocalDate.parse(now.toString().take(10))
    }

    /** A server whose PATCHes wait on [gates] (in order) when present, and fail with the error queued for them. */
    private class Server(var value: NotificationSettings) : NotificationSettingsApi {
        val patches = mutableListOf<NotificationSettingsUpdate>()
        val gates = ArrayDeque<CompletableDeferred<AppError?>>()
        var gets = 0
        var getError: AppError? = null

        override suspend fun get(): ApiResult<NotificationSettings> {
            gets++
            return getError?.let { ApiResult.Err(it) } ?: ApiResult.Ok(value)
        }

        override suspend fun patch(update: NotificationSettingsUpdate): ApiResult<NotificationSettings> {
            patches += update
            val error = gates.removeFirstOrNull()?.await()
            if (error != null) return ApiResult.Err(error)
            value = value.copy(
                overBudgetEnabled = update.overBudgetEnabled ?: value.overBudgetEnabled,
                reauthEnabled = update.reauthEnabled ?: value.reauthEnabled,
                upcomingEnabled = update.upcomingEnabled ?: value.upcomingEnabled,
                reviewDigestEnabled = update.reviewDigestEnabled ?: value.reviewDigestEnabled,
                quietHoursEnabled = update.quietHoursEnabled ?: value.quietHoursEnabled,
                quietStart = update.quietStart ?: value.quietStart,
                quietEnd = update.quietEnd ?: value.quietEnd,
            )
            return ApiResult.Ok(value)
        }

        fun gate(): CompletableDeferred<AppError?> = CompletableDeferred<AppError?>().also { gates += it }
    }

    private val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-12")

    private class Env(scope: TestScope, initial: NotificationSettings) {
        val server = Server(initial)
        val clock = TestClock(Instant.parse("2026-12-23T18:00:00Z"))
        val coordinator = CacheCoordinator()
        val repo = NotificationSettingsRepositoryImpl(server, clock, coordinator, scope.backgroundScope)
        val shown get() = repo.settings.value.value!!
    }

    private fun TestScope.loaded(initial: NotificationSettings = owner): Env = Env(this, initial)

    @Test fun `a switch saves optimistically, one field per patch`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val gate = env.server.gate()
        val save = async { env.repo.setEnabled(NotificationSwitch.ReviewDigest, true) }
        assertTrue(env.shown.reviewDigestEnabled)
        gate.complete(null)
        assertIs<ApiResult.Ok<Unit>>(save.await())
        assertEquals(listOf(NotificationSettingsUpdate(reviewDigestEnabled = true)), env.server.patches)
        assertTrue(env.shown.reviewDigestEnabled)
    }

    @Test fun `rapid A then B on one switch sends both in order, B wins`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val g1 = env.server.gate(); val g2 = env.server.gate()
        val a = async { env.repo.setEnabled(NotificationSwitch.OverBudget, false) }
        val b = async { env.repo.setEnabled(NotificationSwitch.OverBudget, true) }
        assertTrue(env.shown.overBudgetEnabled)
        g1.complete(null); g2.complete(null)
        assertIs<ApiResult.Ok<Unit>>(a.await()); assertIs<ApiResult.Ok<Unit>>(b.await())
        assertEquals(listOf(false, true), env.server.patches.map { it.overBudgetEnabled })
        assertTrue(env.shown.overBudgetEnabled)
    }

    @Test fun `A fails while B is queued, B survives with no error`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val g1 = env.server.gate(); val g2 = env.server.gate()
        val a = async { env.repo.setEnabled(NotificationSwitch.Upcoming, false) }
        val b = async { env.repo.setEnabled(NotificationSwitch.Upcoming, true) }
        val c = async { env.repo.setEnabled(NotificationSwitch.Upcoming, false) }
        g1.complete(AppError.Offline)
        g2.complete(null)
        assertIs<ApiResult.Ok<Unit>>(a.await()); assertIs<ApiResult.Ok<Unit>>(b.await()); assertIs<ApiResult.Ok<Unit>>(c.await())
        // B was replaced by C before it was sent: only the first and the last go out.
        assertEquals(listOf(false, false), env.server.patches.map { it.upcomingEnabled })
        assertEquals(false, env.shown.upcomingEnabled)
    }

    @Test fun `A fails then B fails, back to confirmed with one error`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val g1 = env.server.gate(); val g2 = env.server.gate()
        val a = async { env.repo.setQuietTime(QuietEdge.Start, "23:00") }
        val b = async { env.repo.setQuietTime(QuietEdge.Start, "21:30") }
        g1.complete(AppError.Offline)
        g2.complete(AppError.Offline)
        val results = listOf(a.await(), b.await())
        assertEquals(1, results.count { it is ApiResult.Err })
        assertEquals("22:00", env.shown.quietStart)
    }

    @Test fun `A succeeds then B fails, back to A`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val g1 = env.server.gate(); val g2 = env.server.gate()
        val a = async { env.repo.setQuietTime(QuietEdge.End, "06:30") }
        val b = async { env.repo.setQuietTime(QuietEdge.End, "08:00") }
        g1.complete(null)
        g2.complete(AppError.Offline)
        assertIs<ApiResult.Ok<Unit>>(a.await())
        assertEquals(AppError.Offline, assertIs<ApiResult.Err>(b.await()).error)
        assertEquals("06:30", env.shown.quietEnd)
    }

    @Test fun `two keys failing roll back independently`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val g1 = env.server.gate(); val g2 = env.server.gate()
        val a = async { env.repo.setEnabled(NotificationSwitch.OverBudget, false) }
        val b = async { env.repo.setEnabled(NotificationSwitch.QuietHours, false) }
        g2.complete(null)
        assertIs<ApiResult.Ok<Unit>>(b.await())
        g1.complete(AppError.Offline)
        assertIs<ApiResult.Err>(a.await())
        assertTrue(env.shown.overBudgetEnabled)
        assertEquals(false, env.shown.quietHoursEnabled)
    }

    @Test fun `a refresh keeps a pending save's value`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        val gate = env.server.gate()
        val save = async { env.repo.setEnabled(NotificationSwitch.ReviewDigest, true) }
        env.server.value = env.server.value.copy(upcomingEnabled = false) // changed on another phone
        env.repo.refresh()
        assertTrue(env.shown.reviewDigestEnabled)
        assertEquals(false, env.shown.upcomingEnabled)
        gate.complete(null)
        save.await()
        assertTrue(env.shown.reviewDigestEnabled)
    }

    @Test fun `quiet start can't equal end, and times stay on the half hour`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        assertIs<AppError.Validation>(assertIs<ApiResult.Err>(env.repo.setQuietTime(QuietEdge.Start, "07:00")).error)
        assertIs<AppError.Validation>(assertIs<ApiResult.Err>(env.repo.setQuietTime(QuietEdge.End, "07:15")).error)
        assertTrue(env.server.patches.isEmpty())
    }

    @Test fun `a member's re-auth switch fails locally`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded(NotificationSettingsRules.defaults(isOwner = false, mutesMonth = "2026-12"))
        env.repo.refresh()
        val r = assertIs<ApiResult.Err>(env.repo.setEnabled(NotificationSwitch.Reauth, false))
        assertEquals(NotificationSettingsDisplay.OWNER_ONLY, r.error.message)
        assertTrue(env.server.patches.isEmpty())
    }

    @Test fun `owner_only from the server rolls back and refetches`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        env.server.gate().complete(AppError.OwnerOnly())
        env.server.value = env.server.value.copy(reauthEnabled = null) // now a member
        val r = assertIs<ApiResult.Err>(env.repo.setEnabled(NotificationSwitch.Reauth, false))
        assertEquals(NotificationSettingsDisplay.OWNER_ONLY, r.error.message)
        advanceUntilIdle()
        assertEquals(2, env.server.gets)
        assertNull(env.shown.reauthEnabled)
    }

    @Test fun `refreshIfStale after five minutes or a new day`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        assertIs<ApiResult.Ok<NotificationSettings>>(env.repo.refreshIfStale()) // nothing cached
        assertNull(env.repo.refreshIfStale())
        env.clock.now += 4.minutes
        assertNull(env.repo.refreshIfStale())
        env.clock.now += 2.minutes
        assertIs<ApiResult.Ok<NotificationSettings>>(env.repo.refreshIfStale())
        env.clock.now = Instant.parse("2026-12-23T23:59:00Z")
        env.repo.refresh()
        env.clock.now = Instant.parse("2026-12-24T00:01:00Z")
        assertIs<ApiResult.Ok<NotificationSettings>>(env.repo.refreshIfStale())
    }

    @Test fun `a failed load keeps the cached copy and the error`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        env.server.getError = AppError.Offline
        env.repo.refresh()
        assertEquals(AppError.Offline, env.repo.settings.value.error)
        assertTrue(env.repo.settings.value.value != null)
    }

    @Test fun `sign-out clears`() = runTest(UnconfinedTestDispatcher()) {
        val env = loaded()
        env.repo.refresh()
        env.coordinator.clearAll()
        assertNull(env.repo.settings.value.value)
    }
}
