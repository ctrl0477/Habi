package io.github.ctrl0477.habi.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.time.Instant

/** Habi only ever has one alarm set: the next moment at which something could change. */
class AndroidAlarms(private val context: Context) : AlarmSetter {
    private val manager = context.getSystemService(AlarmManager::class.java)

    override fun wakeAt(moment: Instant?) {
        if (moment == null) {
            manager.cancel(pendingIntent(0))
        } else {
            val at = moment.toEpochMilli()
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent(at))
        }
    }

    private fun pendingIntent(plannedFor: Long) = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, HabiReceiver::class.java)
            .setAction(HabiReceiver.ACTION_ALARM)
            .putExtra(HabiReceiver.EXTRA_PLANNED_FOR, plannedFor),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
