package ru.tabelpro.app.data

import android.content.Context
import androidx.room.*

@Entity(tableName = "shifts")
data class WorkShift(
    @PrimaryKey val id: String,
    val date: String,
    val hours: Double,
    val overtime: Double,
    val rate: Double,
    val note: String = ""
)

@Entity(tableName = "payments")
data class Payment(
    @PrimaryKey val id: String,
    val date: String,
    val type: String,
    val amount: Double,
    val note: String = ""
)

@Entity(tableName = "food")
data class FoodExpense(
    @PrimaryKey val id: String,
    val date: String,
    val amount: Double,
    val note: String = ""
)

@Dao
interface TimesheetDao {
    @Query("SELECT * FROM shifts ORDER BY date DESC") suspend fun shifts(): List<WorkShift>
    @Query("SELECT * FROM payments ORDER BY date DESC") suspend fun payments(): List<Payment>
    @Query("SELECT * FROM food ORDER BY date DESC") suspend fun food(): List<FoodExpense>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putShift(value: WorkShift)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putPayment(value: Payment)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putFood(value: FoodExpense)
    @Query("DELETE FROM shifts WHERE id = :id") suspend fun deleteShift(id: String)
    @Query("DELETE FROM payments WHERE id = :id") suspend fun deletePayment(id: String)
    @Query("DELETE FROM food WHERE id = :id") suspend fun deleteFood(id: String)
    @Query("DELETE FROM shifts") suspend fun clearShifts()
    @Query("DELETE FROM payments") suspend fun clearPayments()
    @Query("DELETE FROM food") suspend fun clearFood()
}

@Database(entities = [WorkShift::class, Payment::class, FoodExpense::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): TimesheetDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun get(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "tabel-pro.db").build().also { INSTANCE = it }
        }
    }
}
