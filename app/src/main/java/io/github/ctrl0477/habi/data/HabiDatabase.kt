package io.github.ctrl0477.habi.data

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow

// Clock times are stored as minutes after midnight, dates as ISO text, and moments as epoch milliseconds.

@Entity(tableName = "todo")
data class TodoRow(
    @PrimaryKey val id: String,
    val title: String,
    val note: String,
    @ColumnInfo(name = "due_minute") val dueMinute: Int?,
    @ColumnInfo(name = "cutoff_minute") val cutoffMinute: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** Removed to-dos are hidden, not deleted, so past days stay in the history. */
    @ColumnInfo(name = "removed_at") val removedAt: Long? = null,
)

@Entity(
    tableName = "todo_condition",
    foreignKeys = [
        ForeignKey(TodoRow::class, ["id"], ["todo_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(TodoRow::class, ["id"], ["required_todo_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PlaceRow::class, ["id"], ["place_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("todo_id"), Index("required_todo_id"), Index("place_id")],
)
data class ConditionRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "todo_id") val todoId: String,
    val type: String,
    @ColumnInfo(name = "required_todo_id") val requiredTodoId: String? = null,
    @ColumnInfo(name = "place_id") val placeId: String? = null,
)

@Entity(tableName = "place")
data class PlaceRow(
    @PrimaryKey val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    @ColumnInfo(name = "radius_meters") val radiusMeters: Int,
)

@Entity(
    tableName = "todo_day",
    primaryKeys = ["todo_id", "date"],
    foreignKeys = [ForeignKey(TodoRow::class, ["id"], ["todo_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("date")],
)
data class TodoDayRow(
    @ColumnInfo(name = "todo_id") val todoId: String,
    val date: String,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    val state: String,
    @ColumnInfo(name = "reminded_at") val remindedAt: Long? = null,
    @ColumnInfo(name = "waiting_for") val waitingFor: String? = null,
)

@Entity(
    tableName = "place_check",
    foreignKeys = [ForeignKey(PlaceRow::class, ["id"], ["place_id"], onDelete = ForeignKey.CASCADE)],
)
data class PlaceCheckRow(
    @PrimaryKey @ColumnInfo(name = "place_id") val placeId: String,
    val state: String,
    @ColumnInfo(name = "distance_meters") val distanceMeters: Double?,
    @ColumnInfo(name = "checked_at") val checkedAt: Long,
    @ColumnInfo(name = "next_check_at") val nextCheckAt: Long,
    val repeats: Int,
)

@Entity(tableName = "report_entry", indices = [Index("at")])
data class ReportRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    /** The to-do's title at the time, so the entry still reads correctly after a rename. */
    val title: String?,
    val kind: String,
    val message: String,
    val detail: String?,
)

data class LastDay(@ColumnInfo(name = "todo_id") val todoId: String, @ColumnInfo(name = "last_date") val lastDate: String)

@Dao
interface HabiDao {
    @Query("SELECT * FROM todo WHERE removed_at IS NULL ORDER BY created_at, id")
    fun watchTodos(): Flow<List<TodoRow>>

    @Query("SELECT * FROM todo WHERE removed_at IS NULL ORDER BY created_at, id")
    suspend fun todos(): List<TodoRow>

    @Upsert
    suspend fun saveTodo(todo: TodoRow)

    @Query("UPDATE todo SET removed_at = :at WHERE id = :id")
    suspend fun markRemoved(id: String, at: Long)

    @Query("SELECT * FROM todo_condition ORDER BY id")
    fun watchConditions(): Flow<List<ConditionRow>>

    @Query("SELECT * FROM todo_condition ORDER BY id")
    suspend fun conditions(): List<ConditionRow>

    @Insert
    suspend fun addConditions(conditions: List<ConditionRow>)

    @Query("DELETE FROM todo_condition WHERE todo_id = :todoId")
    suspend fun clearConditionsOf(todoId: String)

    @Query("DELETE FROM todo_condition WHERE required_todo_id = :todoId")
    suspend fun clearConditionsOn(todoId: String)

    @Query("SELECT * FROM place ORDER BY name")
    fun watchPlaces(): Flow<List<PlaceRow>>

    @Query("SELECT * FROM place ORDER BY name")
    suspend fun places(): List<PlaceRow>

    @Upsert
    suspend fun savePlace(place: PlaceRow)

    @Query("SELECT * FROM place_check")
    suspend fun placeChecks(): List<PlaceCheckRow>

    @Upsert
    suspend fun savePlaceCheck(check: PlaceCheckRow)

    @Query("UPDATE place_check SET next_check_at = :at WHERE place_id = :placeId")
    suspend fun setNextCheck(placeId: String, at: Long)

    @Query("DELETE FROM place_check WHERE place_id = :placeId")
    suspend fun clearPlaceCheck(placeId: String)

    @Query("SELECT * FROM todo_day WHERE date = :date")
    fun watchDay(date: String): Flow<List<TodoDayRow>>

    @Query("SELECT * FROM todo_day WHERE date = :date")
    suspend fun day(date: String): List<TodoDayRow>

    @Query("SELECT DISTINCT date FROM todo_day WHERE date < :today AND state IN ('PENDING', 'WAITING') ORDER BY date")
    suspend fun unfinishedDatesBefore(today: String): List<String>

    @Query("SELECT todo_id, MAX(date) AS last_date FROM todo_day GROUP BY todo_id")
    suspend fun lastDays(): List<LastDay>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addDays(days: List<TodoDayRow>)

    @Query("DELETE FROM todo_day WHERE date > :today AND completed_at IS NULL")
    suspend fun clearUntouchedDaysAfter(today: String)

    @Query("UPDATE todo_day SET completed_at = :at WHERE todo_id = :todoId AND date = :date")
    suspend fun setCompleted(todoId: String, date: String, at: Long?)

    @Query("UPDATE todo_day SET state = :state, reminded_at = :remindedAt, waiting_for = :waitingFor WHERE todo_id = :todoId AND date = :date")
    suspend fun setReminder(todoId: String, date: String, state: String, remindedAt: Long?, waitingFor: String?)

    @Insert
    suspend fun addReport(entry: ReportRow)

    @Query("SELECT * FROM report_entry ORDER BY at DESC, id DESC")
    fun watchReport(): Flow<List<ReportRow>>

    @Query("SELECT * FROM report_entry ORDER BY at DESC, id DESC")
    suspend fun report(): List<ReportRow>

    @Query("DELETE FROM report_entry WHERE at < :before")
    suspend fun clearReportBefore(before: Long)
}

@Database(
    entities = [
        TodoRow::class, ConditionRow::class, PlaceRow::class,
        TodoDayRow::class, PlaceCheckRow::class, ReportRow::class,
    ],
    version = 1,
)
abstract class HabiDatabase : RoomDatabase() {
    abstract fun dao(): HabiDao

    companion object {
        const val FILE_NAME = "habi.db"

        /** Never add a destructive fallback here: every version change needs a tested migration. */
        fun open(context: Context, name: String? = FILE_NAME): HabiDatabase {
            val builder = if (name == null) {
                Room.inMemoryDatabaseBuilder<HabiDatabase>(context)
            } else {
                Room.databaseBuilder<HabiDatabase>(context, name)
            }
            return builder
                .setDriver(AndroidSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        }
    }
}
