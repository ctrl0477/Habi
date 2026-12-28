package io.github.ctrl0477.habi.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.ctrl0477.habi.HabiApplication
import io.github.ctrl0477.habi.MainActivity
import io.github.ctrl0477.habi.domain.Condition
import io.github.ctrl0477.habi.domain.Place
import io.github.ctrl0477.habi.domain.Todo
import io.github.ctrl0477.habi.habi
import io.github.ctrl0477.habi.reminders.SystemEventReceiver
import java.io.File
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Uses the real app, screens and Android services inside Robolectric's simulated Android 17. */
@RunWith(RobolectricTestRunner::class)
@Config(application = HabiApplication::class, qualifiers = "w411dp-h914dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = rule.activity.habi

    @Before
    fun allowNotifications() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun waitFor(text: String) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** Writes a picture for a person to look at, when a folder is given. */
    private fun picture(name: String) {
        val folder = System.getenv("HABI_SCREENSHOT_DIR") ?: return
        rule.waitForIdle()
        val bitmap = rule.onNode(isRoot()).captureToImage().asAndroidBitmap()
        File(folder, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `adds a to-do with a new required to-do, then ticks it off`() {
        waitFor("Nothing here yet")
        rule.onNodeWithContentDescription("Add a to-do").performClick()
        waitFor("New to-do")
        rule.onNode(hasSetTextAction() and hasText("To-do")).performTextInput("Brush Teeth")
        rule.onNodeWithText("Wait for another to-do").performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("Or add a new one")).performTextInput("Eat Lunch")
        rule.onNodeWithText("Add").performClick()
        waitFor("is ticked off")
        picture("edit")
        rule.onNodeWithText("Save").performClick()
        waitFor("Brush Teeth")

        rule.onNodeWithText("Eat Lunch").assertExists()
        rule.onNodeWithContentDescription("Eat Lunch").performClick()
        waitFor("Done")
        val saved = runBlocking { app.store.todos() }.associateBy { it.title }
        assertEquals(
            listOf(Condition.TodoDone(saved.getValue("Eat Lunch").id)),
            saved.getValue("Brush Teeth").conditions,
        )
    }

    @Test
    fun `shows waiting, home and report screens`() {
        runBlocking {
            app.engine.savePlace(Place(Place.HOME_ID, "Home", 10.0, 20.0, 150))
            app.engine.saveTodo(Todo("eat", "Eat Lunch"))
            app.engine.saveTodo(
                Todo(
                    "brush", "Brush Teeth", "Two minutes", LocalTime.MIDNIGHT, LocalTime.of(23, 59),
                    listOf(Condition.TodoDone("eat"), Condition.AtPlace(Place.HOME_ID)),
                ),
            )
        }
        waitFor("Brush Teeth")
        rule.onNodeWithText("Brush Teeth").performClick()
        waitFor("At home")
        picture("daily")
        rule.onNodeWithText("Edit").performClick()
        waitFor("Edit to-do")
        picture("edit-home")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Report").performClick()
        waitFor("start tomorrow")
        picture("report")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithContentDescription("Settings").performClick()
        waitFor("How close counts as home")
        picture("settings")
    }

    @Test
    fun `sets a real alarm again after a restart`() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        runBlocking { app.engine.saveTodo(Todo("a", "Water the plants", due = LocalTime.of(9, 0))) }
        assertNotNull(alarms.peekNextScheduledAlarm())
        alarms.scheduledAlarms.clear()
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setClass(app, SystemEventReceiver::class.java))
        rule.waitUntil(10_000) { alarms.peekNextScheduledAlarm() != null }
    }

    @Test
    fun `the notification's Done button ticks off the to-do`() {
        val todo = Todo("a", "Water the plants")
        runBlocking {
            app.engine.saveTodo(todo)
            app.notifier.remind(todo)
        }
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        val shown = manager.allNotifications.single()
        shown.actions.single().actionIntent.send()
        waitFor("Everything is done for today")
        assertEquals(0, manager.allNotifications.size)
    }

    @Test
    fun `has no internet permission`() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(Manifest.permission.INTERNET in info.requestedPermissions!!)
    }
}
