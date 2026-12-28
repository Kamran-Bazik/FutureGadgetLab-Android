package gadgetlab.app.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import gadgetlab.app.LabApp
import gadgetlab.app.MainActivity
import gadgetlab.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The daily check. Only scheduled while the user has it switched on. */
class CheckJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val lab = (application as LabApp).lab
        if (!lab.settings.dailyCheck) return false
        work = lab.scope.launch {
            try {
                lab.checkNow()
                Notices.show(applicationContext, lab.freshNews())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Tomorrow is another try; the app itself shows what could not be checked.
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    companion object {
        private const val ID = 1
        private const val DAY = 24L * 60 * 60 * 1000

        fun schedule(context: Context, on: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!on) {
                scheduler.cancel(ID)
                return
            }
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, CheckJob::class.java))
                    .setPeriodic(DAY)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}

object Notices {
    private const val CHANNEL = "news"

    fun show(context: Context, lines: List<String>) {
        if (lines.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "New builds and versions", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val style = Notification.InboxStyle()
        lines.take(6).forEach { style.addLine(it) }
        if (lines.size > 6) style.setSummaryText("and ${lines.size - 6} more")
        manager.notify(
            1,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_flask)
                .setColor(context.getColor(R.color.lab_teal))
                .setContentTitle(if (lines.size == 1) "1 program has news" else "${lines.size} programs have news")
                .setContentText(lines.first())
                .setStyle(style)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
