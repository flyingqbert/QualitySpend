import Foundation
@preconcurrency import Shared

/// The New / Edit goal form as typed (Android `GoalForm`). Shared `GoalFormInput.check` validates it; the words are here.
struct GoalForm {
    var name = ""
    var goalText = ""
    var accountId: String?
    var autoSave = true
    var amountText = ""
    var schedule = GoalSchedule.dayOfMonth
    var dayText = "1"
    var lastDay = false
    /// The picked payer (paycheck schedule).
    var paycheck: PaycheckSchedule?
    /// "Every [N] paychecks".
    var everyText = "1"
    var increaseOn = false
    var increaseKind = IncreaseKind.percent
    /// "5" (%) or "25" ($).
    var increaseText = ""
    var increaseMonthsText = GoalFormInput.companion.DEFAULT_INCREASE_MONTHS
    var errors: [GoalFormField: String] = [:]
    var saving = false

    init(accountId: String? = nil) { self.accountId = accountId }

    init(_ g: SavingsGoal) {
        let f = GoalFormInput.companion.from(g: g)
        name = f.name
        goalText = f.goalText
        accountId = f.accountId
        autoSave = f.autoSave
        amountText = f.amountText
        schedule = f.schedule
        dayText = f.dayText
        lastDay = f.lastDay
        paycheck = f.paycheck
        everyText = f.everyText
        increaseOn = f.increaseOn
        increaseKind = f.increaseKind
        increaseText = f.increaseText
        increaseMonthsText = f.increaseMonthsText
    }

    var input: GoalFormInput {
        GoalFormInput(
            name: name, goalText: goalText, accountId: accountId, autoSave: autoSave, amountText: amountText, schedule: schedule,
            dayText: dayText, lastDay: lastDay, paycheck: paycheck, everyText: everyText, increaseOn: increaseOn,
            increaseKind: increaseKind, increaseText: increaseText, increaseMonthsText: increaseMonthsText
        )
    }

    /// Unticking "Last day" with no day typed falls back to the 28th (the last day every month has).
    mutating func setLastDay(_ on: Bool) {
        if !on, dayText.trimmingCharacters(in: .whitespaces).isEmpty { dayText = "28" }
        lastDay = on
        errors[.day] = nil
    }

    /// Another account: a payer picked for the old one doesn't carry over.
    mutating func setAccount(_ id: String) {
        if id != accountId { paycheck = nil }
        accountId = id
        errors[.account] = nil
    }

    /// Sets the field errors; the draft when there are none.
    mutating func validate(accountRequired: Bool) -> GoalDraft? {
        let check = input.check(accountRequired: accountRequired)
        errors = [:]
        for f in GoalFormField.allCases {
            if let p = check.problem(field: f) { errors[f] = Self.text(p) }
        }
        return check.draft
    }

    /// After a failed save: a duplicate name goes under Name; anything else is returned for a toast.
    mutating func failed(_ error: AppError) -> String? {
        saving = false
        if case .duplicateName = onEnum(of: error) {
            errors[.name] = error.message
            return nil
        }
        return error.writeMessage
    }

    private static func text(_ p: GoalFormProblem) -> String {
        switch p {
        case .nameBlank: "Give the goal a name."
        case .nameTooLong: "Goal names can be up to \(GoalMath.shared.NAME_MAX) characters."
        case .goalMissing: "Enter the goal amount."
        case .goalTooLarge, .amountTooLarge: tooLarge
        case .accountMissing: "Pick an account."
        case .amountMissing: "Enter how much to set aside each month."
        case .dayInvalid: "Pick a day from 1 to 28."
        case .paycheckMissing: "Pick which paycheck to save from."
        case .everyInvalid: "Enter 1 to \(GoalMath.shared.PAYCHECK_EVERY_MAX) paychecks."
        case .increasePercentInvalid: "Enter a percent up to 100."
        case .increaseAmountInvalid: "Enter how much to add."
        case .increaseMonthsInvalid: "Enter 1 to \(GoalMath.shared.INCREASE_MONTHS_MAX) months."
        }
    }

    static let tooLarge = "That's more than this app can track ($10 million)."
    static let onPaper = "Set aside on paper: nothing moves at the bank."
}
