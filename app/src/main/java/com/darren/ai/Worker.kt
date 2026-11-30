package com.darren.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import java.util.concurrent.TimeUnit

/** Background messages in the notification bar (runs even when the app is closed). */
class NudgeWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val pr = App.prefs
        if (!pr.notif.value) return Result.success()
        if (Build_ok(applicationContext)) {
            val n = pr.name.value.ifBlank { "there" }
            val msg = when (pr.personality.value) {
                0 -> listOf("Hi $n, I hope you're doing okay today. I'm here if you want to talk.", "You're doing better than you think, $n.")
                1 -> listOf("$n, ready to answer questions or run calculations.", "Tip: ask me to explain any concept briefly.")
                else -> listOf("Hey $n! Got any questions for me today?", "Miss you, $n! Come chat with Darren Ai.")
            }.random()
            val note = NotificationCompat.Builder(applicationContext, "darren").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Darren Ai").setContentText(msg).setStyle(NotificationCompat.BigTextStyle().bigText(msg))
                .setContentIntent(android.app.PendingIntent.getActivity(applicationContext, 0,
                    android.content.Intent(applicationContext, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).build()
            NotificationManagerCompat.from(applicationContext).notify(1, note)
        }
        return Result.success()
    }
    private fun Build_ok(c: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        fun schedule(c: Context, on: Boolean) {
            val wm = WorkManager.getInstance(c)
            if (on) wm.enqueueUniquePeriodicWork("nudge", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<NudgeWorker>(6, TimeUnit.HOURS).build())
            else wm.cancelUniqueWork("nudge")
        }
    }
}
