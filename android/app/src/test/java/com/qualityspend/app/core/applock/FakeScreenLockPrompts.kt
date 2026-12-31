package com.qualityspend.app.core.applock

import androidx.fragment.app.FragmentActivity
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk

/** Records every ask; the test answers with [answer]. Shared by all of a test's Activities. */
class FakeScreenLockPrompts : ScreenLockPrompts {
    val shown = mutableListOf<Pair<Int, AppLockAsk>>()
    private var report: (Int, AppLockAnswer) -> Unit = { _, _ -> }

    override fun create(activity: FragmentActivity, report: (Int, AppLockAnswer) -> Unit): ScreenLockPrompt {
        this.report = report
        return ScreenLockPrompt { id, ask -> shown += id to ask }
    }

    fun answer(answer: AppLockAnswer, id: Int = shown.last().first) = report(id, answer)
}
