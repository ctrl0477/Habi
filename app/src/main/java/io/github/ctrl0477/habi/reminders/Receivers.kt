package io.github.ctrl0477.habi.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.ctrl0477.habi.habi
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Receives Habi's own alarms, arrival alerts and notification buttons. */
class HabiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = runAsync(context) {
        when (intent.action) {
            ACTION_ALARM -> {
                val plannedFor = intent.getLongExtra(EXTRA_PLANNED_FOR, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
                sync(Trigger.ALARM, plannedFor)
            }
            ACTION_ARRIVAL -> sync(Trigger.ARRIVAL)
            ACTION_DONE -> {
                val todoId = intent.getStringExtra(EXTRA_TODO_ID)
                val date = intent.getStringExtra(EXTRA_DATE)
                if (todoId != null && date != null) setDone(todoId, true, LocalDate.parse(date))
            }
        }
    }

    companion object {
        const val ACTION_ALARM = "io.github.ctrl0477.habi.ALARM"
        const val ACTION_ARRIVAL = "io.github.ctrl0477.habi.ARRIVAL"
        const val ACTION_DONE = "io.github.ctrl0477.habi.DONE"
        const val EXTRA_PLANNED_FOR = "planned_for"
        const val EXTRA_TODO_ID = "todo_id"
        const val EXTRA_DATE = "date"
    }
}

/** Android erases alarms on a restart, and clock changes move them, so Habi sets them again. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val trigger = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> Trigger.RESTART
            Intent.ACTION_MY_PACKAGE_REPLACED -> Trigger.UPDATE
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Trigger.CLOCK_CHANGE
            else -> return
        }
        runAsync(context) { sync(trigger) }
    }
}

private fun BroadcastReceiver.runAsync(context: Context, work: suspend ReminderEngine.() -> Unit) {
    val result = goAsync()
    context.habi.scope.launch {
        try {
            context.habi.engine.work()
        } finally {
            result.finish()
        }
    }
}
