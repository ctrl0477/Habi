package io.github.ctrl0477.habi.reminders

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.ctrl0477.habi.MainActivity
import io.github.ctrl0477.habi.R
import io.github.ctrl0477.habi.domain.Todo
import java.time.LocalDate

class AndroidNotifier(private val context: Context) : Notifier {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Your to-do reminders"
                },
                NotificationChannel(LOCATION_CHECKS, "Location checks", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown briefly while Habi checks whether you're home"
                },
            ),
        )
    }

    fun canRemind(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(REMINDERS)?.importance != NotificationManager.IMPORTANCE_NONE

    override fun remind(todo: Todo): Boolean {
        if (!canRemind()) return false
        val done = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, HabiReceiver::class.java)
                .setAction(HabiReceiver.ACTION_DONE)
                .setData(Uri.fromParts("habi", todo.id, null))
                .putExtra(HabiReceiver.EXTRA_TODO_ID, todo.id)
                .putExtra(HabiReceiver.EXTRA_DATE, LocalDate.now().toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, REMINDERS)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle(todo.title)
            .setContentText(todo.note.ifBlank { null })
            .setContentIntent(openApp())
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Done", done).build())
            .build()
        manager.notify(todo.id, REMINDER_ID, notification)
        return true
    }

    override fun cancel(todoId: String) = manager.cancel(todoId, REMINDER_ID)

    fun locationCheck(): Notification = Notification.Builder(context, LOCATION_CHECKS)
        .setSmallIcon(R.drawable.ic_home)
        .setContentTitle("Checking whether you're home")
        .setContentIntent(openApp())
        .build()

    private fun openApp() = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val REMINDERS = "reminders"
        const val LOCATION_CHECKS = "location_checks"
        const val REMINDER_ID = 1
        const val LOCATION_CHECK_ID = 2
    }
}
