package dev.vantara.servicebook.data

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.vantara.servicebook.MainActivity
import dev.vantara.servicebook.ServiceBookApp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Once a day, checks each car's next service date and posts a notification
 * two weeks before it, and again when it's due. Mileage can't be checked
 * automatically, so it is shown on the car instead.
 */
object Reminders {
    const val CHANNEL = "service"
    private const val WORK = "service-reminders"
    const val SOON_DAYS = 14L

    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

@SuppressLint("MissingPermission") // checked with areNotificationsEnabled()
class ReminderWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ServiceBookApp
        val prefs = applicationContext.getSharedPreferences("reminders", Context.MODE_PRIVATE)
        val sent = prefs.getStringSet("sent", emptySet())!!.toMutableSet()
        val today = LocalDate.now()
        val nm = NotificationManagerCompat.from(applicationContext)
        if (Build.VERSION.SDK_INT >= 26) {
            applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(Reminders.CHANNEL, "Service reminders", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        // Without permission, try again tomorrow rather than marking anything as sent.
        if (!nm.areNotificationsEnabled()) return Result.success()
        val records = app.services.records.value
        app.garage.cars.value.forEachIndexed { i, car ->
            val due = app.services.due(car.vin, records) ?: return@forEachIndexed
            val date = due.date ?: return@forEachIndexed
            val days = due.daysLeft(today) ?: return@forEachIndexed
            val stage = when {
                days <= 0 -> "due"
                days <= Reminders.SOON_DAYS -> "soon"
                else -> return@forEachIndexed
            }
            val tag = "${due.from.id}:$stage"
            if (tag in sent) return@forEachIndexed
            val whenText = date.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
            val text = when {
                days < 0 -> "Service was due on $whenText"
                days == 0L -> "Service is due today"
                else -> "Service due on $whenText (in $days days)"
            } + (due.mileage?.let { " or at %,d miles".format(it) } ?: "")
            val open = PendingIntent.getActivity(
                applicationContext, 0,
                Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(applicationContext, Reminders.CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(car.name)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try {
                nm.notify(1000 + i, n)
                sent += tag
            } catch (e: SecurityException) {
                // Notifications not allowed; the car card still shows when it's due.
            }
        }
        prefs.edit().putStringSet("sent", sent).apply()
        return Result.success()
    }
}
