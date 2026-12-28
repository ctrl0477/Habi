package io.github.ctrl0477.habi

import android.app.Application
import android.content.Context
import io.github.ctrl0477.habi.data.HabiDatabase
import io.github.ctrl0477.habi.data.HabiStore
import io.github.ctrl0477.habi.reminders.AndroidAlarms
import io.github.ctrl0477.habi.reminders.AndroidLocationWatcher
import io.github.ctrl0477.habi.reminders.AndroidNotifier
import io.github.ctrl0477.habi.reminders.AndroidTime
import io.github.ctrl0477.habi.reminders.LocationReader
import io.github.ctrl0477.habi.reminders.ReminderEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class HabiApplication : Application() {
    /** Work that must finish even if the screen that started it closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val time by lazy { AndroidTime(this) }
    val store by lazy { HabiStore(HabiDatabase.open(this)) }
    val notifier by lazy { AndroidNotifier(this) }
    val locationReader by lazy { LocationReader(this) }
    val engine by lazy {
        ReminderEngine(store, AndroidAlarms(this), notifier, AndroidLocationWatcher(this), time)
    }

    /** Whether Habi is on screen. Android allows more to a visible app. */
    @Volatile
    var isVisible = false

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
    }
}

val Context.habi: HabiApplication get() = applicationContext as HabiApplication
