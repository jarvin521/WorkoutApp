package com.stride.workouts

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object WorkoutBackup {
    const val PREFS = "workout_backup"
    const val URI_KEY = "destination_uri"
    const val LAST_SUCCESS_KEY = "last_success_millis"
    const val ERROR_KEY = "last_error"
    private const val SCHEDULE_VERSION_KEY = "schedule_version"
    private const val CURRENT_SCHEDULE_VERSION = 2
    private const val PERIODIC_NAME = "press_on_daily_backup"
    private const val IMMEDIATE_NAME = "press_on_backup_now"

    fun schedule(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(URI_KEY, uri.toString())
            .putInt(SCHEDULE_VERSION_KEY, CURRENT_SCHEDULE_VERSION)
            .remove(ERROR_KEY)
            .apply()
        val workManager = WorkManager.getInstance(context)
        // Remove the previous 24-hour periodic schedule when upgrading to the 2 AM schedule.
        workManager.cancelUniqueWork(PERIODIC_NAME)
        workManager.enqueueUniqueWork(PERIODIC_NAME, ExistingWorkPolicy.REPLACE, dailyBackupRequest())
    }

    fun ensureDailySchedule(context: Context) {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uri = preferences.getString(URI_KEY, null) ?: return
        if (preferences.getInt(SCHEDULE_VERSION_KEY, 0) != CURRENT_SCHEDULE_VERSION) {
            schedule(context, Uri.parse(uri))
        }
    }

    internal fun scheduleNextDaily(context: Context) {
        if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(URI_KEY, null) == null) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            PERIODIC_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            dailyBackupRequest()
        )
    }

    private fun dailyBackupRequest() = OneTimeWorkRequestBuilder<WorkoutBackupWorker>()
        .setInitialDelay(delayUntilNextTwoAmMillis(), TimeUnit.MILLISECONDS)
        .setConstraints(wifiConstraints())
        .build()

    private fun delayUntilNextTwoAmMillis(): Long {
        val now = ZonedDateTime.now()
        var nextRun = now.toLocalDate().atTime(LocalTime.of(2, 0)).atZone(now.zone)
        if (!nextRun.isAfter(now)) nextRun = nextRun.plusDays(1)
        return Duration.between(now, nextRun).toMillis().coerceAtLeast(0L)
    }

    fun backupNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<WorkoutBackupWorker>().setConstraints(wifiConstraints()).build()
        )
    }

    fun stop(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(URI_KEY).remove(ERROR_KEY).remove(SCHEDULE_VERSION_KEY).apply()
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_NAME)
    }

    private fun wifiConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .build()

    fun encode(workouts: List<Workout>): String = JSONObject().apply {
        put("format", "press-on-workout-backup")
        put("version", 1)
        put("createdAt", System.currentTimeMillis())
        put("workouts", JSONArray().apply {
            workouts.forEach { workout ->
                put(JSONObject().apply {
                    put("id", workout.id)
                    put("kind", workout.kind)
                    put("startedAt", workout.startedAt)
                    put("durationSeconds", workout.durationSeconds)
                    putNullable("averageHeartRate", workout.averageHeartRate)
                    putNullable("calories", workout.calories)
                    putNullable("output", workout.output)
                    putNullable("distance", workout.distance)
                    putNullable("instructor", workout.instructor)
                    put("heartRateSamples", JSONArray().apply {
                        workout.heartRateSamples.forEach { sample ->
                            put(JSONObject().put("seconds", sample.seconds).put("bpm", sample.bpm))
                        }
                    })
                    put("locationSamples", JSONArray().apply {
                        workout.locationSamples.forEach { sample ->
                            put(JSONObject().put("seconds", sample.seconds)
                                .put("latitude", sample.latitude).put("longitude", sample.longitude))
                        }
                    })
                })
            }
        })
    }.toString()

    fun decode(json: String): List<Workout> {
        val root = JSONObject(json)
        require(root.optString("format") == "press-on-workout-backup") { "This isn't a Press On backup file." }
        require(root.optInt("version") == 1) { "This backup version isn't supported." }
        val items = root.getJSONArray("workouts")
        return buildList(items.length()) {
            for (index in 0 until items.length()) {
                val item = items.getJSONObject(index)
                val heartRate = item.optJSONArray("heartRateSamples") ?: JSONArray()
                val locations = item.optJSONArray("locationSamples") ?: JSONArray()
                add(Workout(
                    id = item.getString("id"),
                    kind = item.getString("kind"),
                    startedAt = item.getLong("startedAt"),
                    durationSeconds = item.getLong("durationSeconds"),
                    averageHeartRate = item.optIntOrNull("averageHeartRate"),
                    calories = item.optIntOrNull("calories"),
                    output = item.optIntOrNull("output"),
                    distance = item.optStringOrNull("distance"),
                    instructor = item.optStringOrNull("instructor"),
                    heartRateSamples = buildList(heartRate.length()) {
                        for (sampleIndex in 0 until heartRate.length()) {
                            val sample = heartRate.getJSONObject(sampleIndex)
                            add(HeartRateSample(sample.getInt("seconds"), sample.getInt("bpm")))
                        }
                    },
                    locationSamples = buildList(locations.length()) {
                        for (sampleIndex in 0 until locations.length()) {
                            val sample = locations.getJSONObject(sampleIndex)
                            add(LocationSample(sample.getInt("seconds"), sample.getDouble("latitude"), sample.getDouble("longitude")))
                        }
                    }
                ))
            }
        }
    }

    private fun JSONObject.putNullable(key: String, value: Any?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (isNull(key)) null else optInt(key)

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key)
}

class WorkoutBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val preferences = applicationContext.getSharedPreferences(WorkoutBackup.PREFS, Context.MODE_PRIVATE)
        val uri = preferences.getString(WorkoutBackup.URI_KEY, null)?.let(Uri::parse)
            ?: return Result.failure()
        return try {
            val json = WorkoutBackup.encode(WorkoutDatabase(applicationContext).readAll())
            applicationContext.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(json.toByteArray(Charsets.UTF_8))
                output.flush()
            } ?: error("The backup location couldn't be opened for writing.")
            preferences.edit().putLong(WorkoutBackup.LAST_SUCCESS_KEY, System.currentTimeMillis())
                .remove(WorkoutBackup.ERROR_KEY).apply()
            WorkoutBackup.scheduleNextDaily(applicationContext)
            Result.success()
        } catch (error: Exception) {
            preferences.edit().putString(WorkoutBackup.ERROR_KEY, error.message ?: "Backup failed").apply()
            Result.retry()
        }
    }
}
