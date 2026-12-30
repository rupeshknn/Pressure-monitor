package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "monitors")
data class MonitorEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val name: String,
  val channelId: Long,
  val readApiKey: String,
  val fieldNumber: Int,
  val multiplier: Double,
  val unitLabel: String,
  val createdAtMillis: Long,
  val alertEnabled: Boolean = false,
  val alertThreshold: Double? = null,
  val livePassword: String = "",
)

@Entity(tableName = "app_meta")
data class AppMetaEntity(
  @PrimaryKey val key: String,
  val value: String,
)

fun MonitorEntity.toDomain(): MonitorConfig =
  MonitorConfig(
    id = id,
    name = name,
    channelId = channelId,
    readApiKey = readApiKey,
    fieldNumber = fieldNumber.coerceIn(ThingSpeakConfig.MIN_FIELD_NUMBER, ThingSpeakConfig.MAX_FIELD_NUMBER),
    multiplier = multiplier,
    unitLabel = unitLabel,
    createdAtMillis = createdAtMillis,
    alertEnabled = alertEnabled,
    alertThreshold = alertThreshold?.takeIf { it.isFinite() },
    livePassword = livePassword,
  )

fun MonitorConfig.toEntity(): MonitorEntity =
  MonitorEntity(
    id = id,
    name = name.trim(),
    channelId = channelId,
    readApiKey = readApiKey.trim(),
    fieldNumber = fieldNumber.coerceIn(ThingSpeakConfig.MIN_FIELD_NUMBER, ThingSpeakConfig.MAX_FIELD_NUMBER),
    multiplier = multiplier,
    unitLabel = unitLabel.trim(),
    createdAtMillis = if (createdAtMillis > 0L) createdAtMillis else System.currentTimeMillis(),
    alertEnabled = alertEnabled && alertThreshold != null && alertThreshold.isFinite(),
    alertThreshold = alertThreshold?.takeIf { it.isFinite() },
    livePassword = livePassword,
  )

@Dao
interface MonitorDao {
  @Query("SELECT * FROM monitors ORDER BY createdAtMillis ASC, id ASC")
  fun observeMonitors(): Flow<List<MonitorEntity>>

  @Query("SELECT * FROM monitors WHERE alertEnabled = 1 AND alertThreshold IS NOT NULL")
  suspend fun getMonitorsWithActiveAlerts(): List<MonitorEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertMonitor(entity: MonitorEntity): Long

  @Update
  suspend fun updateMonitor(entity: MonitorEntity)

  @Query("DELETE FROM monitors WHERE id = :id")
  suspend fun deleteMonitorById(id: Long)

  @Query("SELECT value FROM app_meta WHERE `key` = :key LIMIT 1")
  suspend fun getMetaValue(key: String): String?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun setMetaValue(meta: AppMetaEntity)

  @Query("DELETE FROM app_meta WHERE `key` = :key")
  suspend fun deleteMetaValue(key: String)
}

@Database(
  entities = [MonitorEntity::class, AppMetaEntity::class],
  version = 4,
  exportSchema = false,
)
abstract class MonitorDatabase : RoomDatabase() {
  abstract fun monitorDao(): MonitorDao

  companion object {
    val MIGRATION_1_2: Migration =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE monitors ADD COLUMN alertEnabled INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE monitors ADD COLUMN alertThreshold REAL")
        }
      }

    val MIGRATION_2_3: Migration =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            """
            UPDATE monitors
            SET multiplier = 1.0,
                unitLabel = 'torr',
                alertThreshold = CASE
                  WHEN alertThreshold IS NOT NULL THEN alertThreshold * 1e-8
                  ELSE NULL
                END
            WHERE channelId = 3540733
              AND ABS(multiplier - 100000000.0) < 1.0
              AND LOWER(TRIM(unitLabel)) = '1e-8 torr'
            """.trimIndent(),
          )
        }
      }

    val MIGRATION_3_4: Migration =
      object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE monitors ADD COLUMN livePassword TEXT NOT NULL DEFAULT ''")
        }
      }

    @Volatile private var instance: MonitorDatabase? = null

    fun getInstance(context: Context): MonitorDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                MonitorDatabase::class.java,
                "torr_monitor.db",
              )
              .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
              .build()
              .also { instance = it }
        }
    }
  }
}

interface MonitorStore {
  fun observeMonitors(): Flow<List<MonitorConfig>>

  suspend fun ensureDefaultSeeded()

  suspend fun insertMonitor(config: MonitorConfig): Long

  suspend fun updateMonitor(config: MonitorConfig)

  suspend fun deleteMonitor(id: Long)

  suspend fun isAlertTriggered(monitorId: Long): Boolean = false

  suspend fun setAlertTriggered(monitorId: Long, triggered: Boolean) {}
}

class RoomMonitorStore(private val dao: MonitorDao) : MonitorStore {
  override fun observeMonitors(): Flow<List<MonitorConfig>> =
    dao.observeMonitors().map { entities -> entities.map { it.toDomain() } }

  override suspend fun ensureDefaultSeeded() {
    val alreadySeeded = dao.getMetaValue(META_SEEDED_DEFAULT) == "true"
    if (!alreadySeeded) {
      dao.insertMonitor(MonitorConfig.defaultMonitor().toEntity())
      dao.setMetaValue(AppMetaEntity(key = META_SEEDED_DEFAULT, value = "true"))
    }
  }

  override suspend fun insertMonitor(config: MonitorConfig): Long =
    dao.insertMonitor(config.toEntity())

  override suspend fun updateMonitor(config: MonitorConfig) {
    dao.updateMonitor(config.toEntity())
  }

  override suspend fun deleteMonitor(id: Long) {
    dao.deleteMonitorById(id)
    dao.deleteMetaValue(alertTriggeredKey(id))
  }

  override suspend fun isAlertTriggered(monitorId: Long): Boolean =
    dao.getMetaValue(alertTriggeredKey(monitorId)) == "true"

  override suspend fun setAlertTriggered(monitorId: Long, triggered: Boolean) {
    if (triggered) {
      dao.setMetaValue(AppMetaEntity(key = alertTriggeredKey(monitorId), value = "true"))
    } else {
      dao.deleteMetaValue(alertTriggeredKey(monitorId))
    }
  }

  companion object {
    private const val META_SEEDED_DEFAULT = "seeded_default_monitor_3540733"

    fun alertTriggeredKey(monitorId: Long): String = "alert_below_threshold_$monitorId"
  }
}
