package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.toUuidOr400
import com.qualityspend.shared.api.CreateRetirementPersonRequest
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementPreviewPersonDto
import com.qualityspend.shared.api.RetirementPreviewRequest
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.api.UpdateRetirementPersonRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.projectionDto
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.datetime.YearMonth as KYearMonth

private const val PERSON_COLUMNS =
    """id, position, name, birth_month, salary_cents, contribution_bp, match_bp, match_up_to_bp, pension_bp, balance_cents,
       balance_updated_at, stop_work_month, withdrawal_age, retirement_years, contribution_kind, contribution_monthly_cents,
       match_kind, match_monthly_cents"""

private fun ResultSet.personDto() = RetirementPersonDto(
    id = uuid("id").toString(),
    position = getInt("position"),
    name = getString("name"),
    birthMonth = monthText(date("birth_month")),
    salaryCents = getLong("salary_cents"),
    contributionBp = getInt("contribution_bp"),
    matchBp = getInt("match_bp"),
    matchUpToBp = getInt("match_up_to_bp"),
    pensionBp = getInt("pension_bp"),
    balanceCents = getLong("balance_cents"),
    balanceUpdatedAt = getTimestamp("balance_updated_at").toInstant().toString(),
    stopWorkMonth = monthText(date("stop_work_month")),
    withdrawalAge = getInt("withdrawal_age"),
    retirementYears = getInt("retirement_years"),
    contributionKind = getString("contribution_kind"),
    contributionMonthlyCents = getLong("contribution_monthly_cents"),
    matchKind = getString("match_kind"),
    matchMonthlyCents = getLong("match_monthly_cents"),
)

private fun RetirementSettingsDto.toDomain() = RetirementSettings(roiBeforeBp, roiAfterBp, taxRateBp)

private fun RetirementPersonDto.toDomain() = RetirementPerson(
    id, position, name, KYearMonth.parse(birthMonth), Money(salaryCents), contributionBp, matchBp, matchUpToBp, pensionBp,
    Money(balanceCents), kotlin.time.Instant.parse(balanceUpdatedAt), KYearMonth.parse(stopWorkMonth), withdrawalAge, retirementYears,
    ContributionKind.parse(contributionKind), Money(contributionMonthlyCents), ContributionKind.parse(matchKind), Money(matchMonthlyCents),
)

/** The fields [RetirementMath.problem] checks (months parsed: a bad one is a 400 naming its field). */
private fun RetirementPersonDto.draft() = RetirementPersonDraft(
    name, parseMonth(birthMonth, "birthMonth"), Money(salaryCents), contributionBp, matchBp, matchUpToBp, pensionBp, Money(balanceCents),
    parseMonth(stopWorkMonth, "stopWorkMonth"), withdrawalAge, retirementYears, parseKind(contributionKind), Money(contributionMonthlyCents),
    parseKind(matchKind, "matchKind"), Money(matchMonthlyCents),
)

/** "percent" | "amount"; anything else is a 400 naming the field. */
private fun parseKind(s: String, field: String = "contributionKind"): ContributionKind =
    ContributionKind.entries.firstOrNull { it.wire == s } ?: throw badRequest("$field must be percent or amount", field = field)

/** "2035-09" from the stored 1st of the month. */
private fun monthText(d: LocalDate) = java.time.YearMonth.from(d).toString()

private fun parseMonth(s: String, field: String): KYearMonth =
    runCatching { KYearMonth.parse(s) }.getOrElse { throw badRequest("$field must be a month like 2035-09", field = field) }

private fun KYearMonth.firstDay(): LocalDate = java.time.YearMonth.parse(toString()).atDay(1)

/**
 * The manual retirement calculator: household settings (created on first change) and 0–2 people per user. Only
 * answers are stored; GET adds the projection from the shared [RetirementMath], which also does the validation both
 * sides use.
 */
class RetirementService(private val db: Db, private val clock: Clock = Clock.systemUTC()) {

    /** The answers plus the projection as of the user's month in [zone] (the same [RetirementMath] the apps run). */
    suspend fun get(userId: UUID, zone: ZoneId): RetirementDto = db.tx {
        val settings = settings(userId)
        val people = people(userId)
        RetirementDto(settings, people, RetirementMath.projectionDto(people.map { it.toDomain() }, settings.toDomain(), month(zone)))
    }

    /**
     * POST /v1/retirement/preview: the saved plan with the request's settings and people overrides applied (each
     * checked like the writes), and its projection from the same [RetirementMath] as of the user's month. Read-only
     * (a READ ONLY transaction, never committed). A person id that isn't one of the caller's is a 404.
     */
    suspend fun preview(userId: UUID, zone: ZoneId, req: RetirementPreviewRequest): RetirementDto {
        val month = month(zone)
        return db.readTx {
            val saved = settings(userId)
            val settings = RetirementSettings(
                req.settings?.roiBeforeBp ?: saved.roiBeforeBp,
                req.settings?.roiAfterBp ?: saved.roiAfterBp,
                req.settings?.taxRateBp ?: saved.taxRateBp,
            )
            RetirementMath.problem(settings)?.let { throw badRequest(it) }
            val people = people(userId).toMutableList()
            val now = clock.instant().toString()
            for ((i, p) in req.people.withIndex()) {
                val rawId = p.id
                if (rawId != null) {
                    val id = rawId.toUuidOr400("people[$i].id").toString()
                    val at = people.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: throw notFound("Person")
                    people[at] = people[at].overriddenBy(p, month)
                } else {
                    val position = (0 until RetirementMath.MAX_PEOPLE).firstOrNull { pos -> people.none { it.position == pos } }
                        ?: throw badRequest("Two people max.")
                    people += newPreviewPerson(p, position, now, month)
                }
            }
            people.sortBy { it.position }
            RetirementDto(
                RetirementSettingsDto(settings.roiBeforeBp, settings.roiAfterBp, settings.taxRateBp),
                people,
                RetirementMath.projectionDto(people.map { it.toDomain() }, settings, month),
            )
        }
    }

    /** [this] saved person with [p]'s fields applied, checked like PATCH. */
    private fun RetirementPersonDto.overriddenBy(p: RetirementPreviewPersonDto, month: KYearMonth): RetirementPersonDto {
        val next = copy(
            name = p.name?.let(::normalizeName) ?: name,
            birthMonth = p.birthMonth ?: birthMonth,
            salaryCents = p.salaryCents ?: salaryCents,
            contributionBp = p.contributionBp ?: contributionBp,
            matchBp = p.matchBp ?: matchBp,
            matchUpToBp = p.matchUpToBp ?: matchUpToBp,
            pensionBp = p.pensionBp ?: pensionBp,
            balanceCents = p.balanceCents ?: balanceCents,
            stopWorkMonth = p.stopWorkMonth ?: stopWorkMonth,
            withdrawalAge = p.withdrawalAge ?: withdrawalAge,
            retirementYears = p.retirementYears ?: retirementYears,
            contributionKind = p.contributionKind ?: contributionKind,
            contributionMonthlyCents = p.contributionMonthlyCents ?: contributionMonthlyCents,
            matchKind = p.matchKind ?: matchKind,
            matchMonthlyCents = p.matchMonthlyCents ?: matchMonthlyCents,
        )
        RetirementMath.problem(next.draft(), month)?.let { throw badRequest(it) }
        return next
    }

    /** Someone not added yet (the Add person wizard): every field is required, checked like POST. */
    private fun newPreviewPerson(p: RetirementPreviewPersonDto, position: Int, now: String, month: KYearMonth): RetirementPersonDto {
        fun <T> need(v: T?, field: String): T = v ?: throw badRequest("$field is required for a new person", field = field)
        val dto = RetirementPersonDto(
            id = "preview-$position", position = position, name = normalizeName(need(p.name, "name")),
            birthMonth = need(p.birthMonth, "birthMonth"), salaryCents = need(p.salaryCents, "salaryCents"),
            contributionBp = p.contributionBp ?: 0, matchBp = p.matchBp ?: 0, matchUpToBp = p.matchUpToBp ?: 0, pensionBp = p.pensionBp ?: 0,
            balanceCents = need(p.balanceCents, "balanceCents"), balanceUpdatedAt = now,
            stopWorkMonth = need(p.stopWorkMonth, "stopWorkMonth"), withdrawalAge = need(p.withdrawalAge, "withdrawalAge"),
            retirementYears = need(p.retirementYears, "retirementYears"),
            contributionKind = p.contributionKind ?: ContributionKind.Percent.wire,
            contributionMonthlyCents = p.contributionMonthlyCents ?: 0,
            matchKind = p.matchKind ?: ContributionKind.Percent.wire,
            matchMonthlyCents = p.matchMonthlyCents ?: 0,
        )
        RetirementMath.problem(dto.draft(), month)?.let { throw badRequest(it) }
        return dto
    }

    suspend fun updateSettings(userId: UUID, req: UpdateRetirementSettingsRequest): RetirementSettingsDto = db.tx {
        val current = settings(userId)
        val next = RetirementSettings(
            req.roiBeforeBp ?: current.roiBeforeBp,
            req.roiAfterBp ?: current.roiAfterBp,
            req.taxRateBp ?: current.taxRateBp,
        )
        RetirementMath.problem(next)?.let { throw badRequest(it) }
        update(
            """INSERT INTO retirement_settings (user_id, roi_before_bp, roi_after_bp, tax_rate_bp) VALUES (?, ?, ?, ?)
               ON CONFLICT (user_id) DO UPDATE SET roi_before_bp = excluded.roi_before_bp, roi_after_bp = excluded.roi_after_bp,
                   tax_rate_bp = excluded.tax_rate_bp, updated_at = now()""",
            userId, next.roiBeforeBp, next.roiAfterBp, next.taxRateBp,
        )
        settings(userId)
    }

    suspend fun create(userId: UUID, zone: ZoneId, req: CreateRetirementPersonRequest): RetirementPersonDto {
        val draft = RetirementPersonDraft(
            name = normalizeName(req.name),
            birthMonth = parseMonth(req.birthMonth, "birthMonth"),
            salary = Money(req.salaryCents),
            contributionBp = req.contributionBp,
            matchBp = req.matchBp,
            matchUpToBp = req.matchUpToBp,
            pensionBp = req.pensionBp,
            balance = Money(req.balanceCents),
            stopWorkMonth = parseMonth(req.stopWorkMonth, "stopWorkMonth"),
            withdrawalAge = req.withdrawalAge,
            retirementYears = req.retirementYears,
            contributionKind = parseKind(req.contributionKind),
            contributionMonthly = Money(req.contributionMonthlyCents),
            matchKind = parseKind(req.matchKind, "matchKind"),
            matchMonthly = Money(req.matchMonthlyCents),
        )
        check(draft, zone)
        return db.tx {
            // The settings row is the per-user lock, so two creates at once can't both take the last spot.
            update("INSERT INTO retirement_settings (user_id) VALUES (?) ON CONFLICT (user_id) DO NOTHING", userId)
            one("SELECT 1 FROM retirement_settings WHERE user_id = ? FOR UPDATE", userId) { }
            val taken = query("SELECT position FROM retirement_people WHERE user_id = ?", userId) { it.getInt("position") }.toSet()
            val position = (0 until RetirementMath.MAX_PEOPLE).firstOrNull { it !in taken } ?: throw badRequest("Two people max.")
            val id = one(
                """INSERT INTO retirement_people (user_id, position, name, birth_month, salary_cents, contribution_bp, match_bp, match_up_to_bp,
                       pension_bp, balance_cents, stop_work_month, withdrawal_age, retirement_years, contribution_kind, contribution_monthly_cents,
                       match_kind, match_monthly_cents)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
                userId, position, draft.name, draft.birthMonth.firstDay(), draft.salary.cents, draft.contributionBp, draft.matchBp,
                draft.matchUpToBp, draft.pensionBp, draft.balance.cents, draft.stopWorkMonth.firstDay(), draft.withdrawalAge, draft.retirementYears,
                draft.contributionKind.wire, draft.contributionMonthly.cents, draft.matchKind.wire, draft.matchMonthly.cents,
            ) { it.uuid("id") }!!
            person(id)
        }
    }

    /**
     * Applies the sent fields and checks the result as a whole (a withdrawal age that lands before the stop month is
     * fine: the math starts withdrawals at the stop month, as the sheet does). Sending a balance stamps balance_updated_at.
     */
    suspend fun update(userId: UUID, id: UUID, zone: ZoneId, req: UpdateRetirementPersonRequest): RetirementPersonDto = db.tx {
        requireOwned(Owned.RETIREMENT_PERSON, id, userId)
        val cur = one("SELECT $PERSON_COLUMNS FROM retirement_people WHERE id = ? FOR UPDATE", id) { it.personDto() }!!
        val draft = RetirementPersonDraft(
            name = req.name?.let(::normalizeName) ?: cur.name,
            birthMonth = parseMonth(req.birthMonth ?: cur.birthMonth, "birthMonth"),
            salary = Money(req.salaryCents ?: cur.salaryCents),
            contributionBp = req.contributionBp ?: cur.contributionBp,
            matchBp = req.matchBp ?: cur.matchBp,
            matchUpToBp = req.matchUpToBp ?: cur.matchUpToBp,
            pensionBp = req.pensionBp ?: cur.pensionBp,
            balance = Money(req.balanceCents ?: cur.balanceCents),
            stopWorkMonth = parseMonth(req.stopWorkMonth ?: cur.stopWorkMonth, "stopWorkMonth"),
            withdrawalAge = req.withdrawalAge ?: cur.withdrawalAge,
            retirementYears = req.retirementYears ?: cur.retirementYears,
            contributionKind = parseKind(req.contributionKind ?: cur.contributionKind),
            contributionMonthly = Money(req.contributionMonthlyCents ?: cur.contributionMonthlyCents),
            matchKind = parseKind(req.matchKind ?: cur.matchKind, "matchKind"),
            matchMonthly = Money(req.matchMonthlyCents ?: cur.matchMonthlyCents),
        )
        check(draft, zone)
        update(
            """UPDATE retirement_people SET name = ?, birth_month = ?, salary_cents = ?, contribution_bp = ?, match_bp = ?, match_up_to_bp = ?,
                   pension_bp = ?, balance_cents = ?, stop_work_month = ?, withdrawal_age = ?, retirement_years = ?,
                   contribution_kind = ?, contribution_monthly_cents = ?, match_kind = ?, match_monthly_cents = ?,
                   balance_updated_at = CASE WHEN ? THEN now() ELSE balance_updated_at END, updated_at = now()
               WHERE id = ?""",
            draft.name, draft.birthMonth.firstDay(), draft.salary.cents, draft.contributionBp, draft.matchBp, draft.matchUpToBp,
            draft.pensionBp, draft.balance.cents, draft.stopWorkMonth.firstDay(), draft.withdrawalAge, draft.retirementYears,
            draft.contributionKind.wire, draft.contributionMonthly.cents, draft.matchKind.wire, draft.matchMonthly.cents,
            req.balanceCents != null, id,
        )
        person(id)
    }

    suspend fun delete(userId: UUID, id: UUID) = db.tx {
        requireOwned(Owned.RETIREMENT_PERSON, id, userId)
        update("DELETE FROM retirement_people WHERE id = ?", id)
    }

    private fun check(d: RetirementPersonDraft, zone: ZoneId) {
        RetirementMath.problem(d, month(zone))?.let { throw badRequest(it) }
    }

    private fun month(zone: ZoneId): KYearMonth = KYearMonth.parse(java.time.YearMonth.from(clock.today(zone)).toString())

    private fun Tx.settings(userId: UUID): RetirementSettingsDto =
        one("SELECT roi_before_bp, roi_after_bp, tax_rate_bp FROM retirement_settings WHERE user_id = ?", userId) {
            RetirementSettingsDto(it.getInt("roi_before_bp"), it.getInt("roi_after_bp"), it.getInt("tax_rate_bp"))
        } ?: RetirementSettings().let { RetirementSettingsDto(it.roiBeforeBp, it.roiAfterBp, it.taxRateBp) }

    private fun Tx.people(userId: UUID): List<RetirementPersonDto> =
        query("SELECT $PERSON_COLUMNS FROM retirement_people WHERE user_id = ? ORDER BY position", userId) { it.personDto() }

    private fun Tx.person(id: UUID): RetirementPersonDto =
        one("SELECT $PERSON_COLUMNS FROM retirement_people WHERE id = ?", id) { it.personDto() } ?: throw notFound("Person")
}
