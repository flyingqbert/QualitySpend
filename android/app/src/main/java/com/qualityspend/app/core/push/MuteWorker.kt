package com.qualityspend.app.core.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.prefs.PushTokenStore
import com.qualityspend.shared.repo.MuteRunner
import com.qualityspend.shared.repo.MuteStep
import org.koin.java.KoinJavaComponent
import java.util.concurrent.TimeUnit

/**
 * Mute, Mute all and Undo from a notification (delivery.md §6.1, events.md §2.1). It first replaces the notification
 * with "Muting Groceries…" (or "Unmuting…"), so the tap shows at once and can't be tapped twice, then hands the call to
 * [MuteWorker], which outlives this process.
 */
/** `QualitySpendApi.setCategoryMuted`, behind an interface so the worker can be tested without the API client. */
fun interface CategoryMuter {
    suspend fun setCategoryMuted(categoryId: String, month: String, muted: Boolean): ApiResult<Unit>
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val req = NotificationIntents.muteRequest(intent.extras) ?: return
        val undo = when (intent.action) {
            ACTION_MUTE -> false
            ACTION_UNDO -> true
            else -> return
        }
        PushNotifier(context).post(if (undo) PushNotifications.unmuting(req) else PushNotifications.muting(req))
        MuteWorker.enqueue(context, req, undo)
    }

    companion object {
        const val ACTION_MUTE = "com.qualityspend.app.MUTE"
        const val ACTION_UNDO = "com.qualityspend.app.UNMUTE"
    }
}

/**
 * One mute or undo: `PUT`/`DELETE /v1/notifications/mutes/{categoryId}/{month}` per category ([MuteRunner]), expedited,
 * on a network, retried with exponential backoff for up to an hour after the tap; then the confirmation with Undo, the
 * failure notice, or (undo done, or signed out meanwhile) nothing.
 */
class MuteWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val notifier = PushNotifier(context)

    override suspend fun doWork(): Result {
        val req = request(inputData) ?: return Result.failure()
        val undo = inputData.getBoolean(KEY_UNDO, false)
        val muter = KoinJavaComponent.get<CategoryMuter>(CategoryMuter::class.java)
        val store = KoinJavaComponent.get<PushTokenStore>(PushTokenStore::class.java)
        val runner = MuteRunner(
            setMuted = muter::setCategoryMuted,
            signedIn = { store.registration() != null },
            now = System::currentTimeMillis,
        )
        when (val step = runner.run(req, undo, inputData.getLong(KEY_TAPPED_AT, System.currentTimeMillis()))) {
            is MuteStep.Show -> notifier.post(step.notification)
            MuteStep.Remove -> notifier.cancel(req.nid)
            MuteStep.Retry -> return Result.retry()
        }
        return Result.success()
    }

    /** Expedited work runs as a foreground service below Android 12, which needs a notification of its own. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val req = request(inputData) ?: MuteRequest("", listOf(""), "")
        val n = notifier.build(if (inputData.getBoolean(KEY_UNDO, false)) PushNotifications.unmuting(req) else PushNotifications.muting(req))
        // Only ever used below Android 12, where a type isn't needed (WorkManager's service declares none).
        return ForegroundInfo(FOREGROUND_ID, n)
    }

    companion object {
        const val TAG = "push-mute"
        private const val FOREGROUND_ID = 2
        private const val KEY_NID = "nid"
        private const val KEY_IDS = "categoryIds"
        private const val KEY_MONTH = "month"
        private const val KEY_NAME = "categoryName"
        private const val KEY_UNDO = "undo"
        private const val KEY_TAPPED_AT = "tappedAt"

        /**
         * One unique job per notification, [ExistingWorkPolicy.REPLACE]: an Undo tapped while its Mute all is still
         * retrying (some categories muted, some not) cancels that job, and the undo unmutes every category (idempotent).
         */
        val POLICY = ExistingWorkPolicy.REPLACE

        fun uniqueName(nid: String) = "$TAG-$nid"

        fun enqueue(context: Context, req: MuteRequest, undo: Boolean) {
            WorkManager.getInstance(context).enqueueUniqueWork(uniqueName(req.nid), POLICY, request(req, undo, System.currentTimeMillis()))
        }

        /** Expedited, on a network, exponential backoff from [BACKOFF_SECONDS]; tagged for sign-out's cancel. */
        internal fun request(req: MuteRequest, undo: Boolean, tappedAt: Long): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<MuteWorker>()
                .setInputData(data(req, undo, tappedAt))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()

        const val BACKOFF_SECONDS = 30L

        internal fun data(req: MuteRequest, undo: Boolean, tappedAt: Long): Data = Data.Builder()
            .putString(KEY_NID, req.nid)
            .putString(KEY_IDS, req.categoryIds.joinToString(","))
            .putString(KEY_MONTH, req.month)
            .putString(KEY_NAME, req.categoryName)
            .putBoolean(KEY_UNDO, undo)
            .putLong(KEY_TAPPED_AT, tappedAt)
            .build()

        internal fun request(data: Data): MuteRequest? {
            val ids = data.getString(KEY_IDS)?.split(",")?.filter { it.isNotEmpty() }.orEmpty()
            return MuteRequest(
                nid = data.getString(KEY_NID) ?: return null,
                categoryIds = ids.ifEmpty { return null },
                month = data.getString(KEY_MONTH) ?: return null,
                categoryName = data.getString(KEY_NAME),
            )
        }
    }
}
