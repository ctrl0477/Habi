package io.github.ctrl0477.habi.reminders

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class AndroidTime(private val context: Context) : TimeSource {
    override fun now(): Instant = Instant.now()
    override fun zone(): ZoneId = ZoneId.systemDefault()
    override fun text(moment: Instant): String = text(moment.atZone(zone()).toLocalTime())

    /** Follows the phone's 12-hour or 24-hour setting. */
    fun text(time: LocalTime): String {
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
        return time.format(DateTimeFormatter.ofPattern(pattern))
    }
}
