package com.stride.workouts.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Observable state shared by the watch screen and the long-running recorder. */
object WorkoutSessionUi {
    var isActive by mutableStateOf(false)
    var isPaused by mutableStateOf(false)
    var kind by mutableStateOf("Strength")
    var elapsedSeconds by mutableStateOf(0L)
    var heartRate by mutableStateOf<Int?>(null)
    var status by mutableStateOf("Ready")
}

/** Owns the Health Services callback and timer for the full workout, even when the screen sleeps. */
class WorkoutRecordingService : Service() {
    private val exerciseClient by lazy { HealthServices.getClient(this).exerciseClient }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences by lazy { getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }

    private var workoutKind = "Strength"
    private var startedAt = 0L
    private var startedElapsedMs = 0L
    private var totalPausedMs = 0L
    private var pauseStartedMs = 0L
    private val heartRateBuckets = sortedMapOf<Int, Pair<Int, Int>>()
    private val locationSamples = sortedMapOf<Int, WatchLocationSample>()

    private val updateCallback = object : ExerciseUpdateCallback {
        override fun onRegistered() {
            WorkoutSessionUi.status = if (WorkoutSessionUi.isPaused) "Workout paused" else "Workout in progress"
        }

        override fun onRegistrationFailed(throwable: Throwable) {
            WorkoutSessionUi.status = "Heart-rate tracking needs attention"
        }

        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            update.latestMetrics.getData(DataType.HEART_RATE_BPM).forEach { point ->
                val bpm = point.value.toInt()
                if (bpm in 30..240) {
                    WorkoutSessionUi.heartRate = bpm
                    if (WorkoutSessionUi.isActive && !WorkoutSessionUi.isPaused) {
                        val elapsed = point.timeDurationFromBoot.toMillis() - startedElapsedMs - totalPausedMs
                        if (elapsed >= 0) {
                            val second = ((elapsed / 5_000) * 5).toInt()
                            val (total, count) = heartRateBuckets[second] ?: (0 to 0)
                            heartRateBuckets[second] = (total + bpm) to (count + 1)
                        }
                    }
                }
            }
            if (workoutKind == "Run" || workoutKind == "Walk") {
                update.latestMetrics.getData(DataType.LOCATION).forEach { point ->
                    if (WorkoutSessionUi.isActive && !WorkoutSessionUi.isPaused) {
                        val elapsed = point.timeDurationFromBoot.toMillis() - startedElapsedMs - totalPausedMs
                        val location = point.value
                        if (elapsed >= 0 && location.latitude.isFinite() && location.longitude.isFinite()) {
                            val second = ((elapsed / 5_000) * 5).toInt()
                            locationSamples[second] = WatchLocationSample(second, location.latitude, location.longitude)
                        }
                    }
                }
            }
            saveSession()
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        serviceScope.launch {
            while (true) {
                delay(1_000)
                if (WorkoutSessionUi.isActive && !WorkoutSessionUi.isPaused) {
                    WorkoutSessionUi.elapsedSeconds = activeElapsedSeconds()
                    saveSession()
                    sendLiveProgress()
                } else if (WorkoutSessionUi.isActive) {
                    sendLiveProgress()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val kind = intent.getStringExtra(EXTRA_KIND) ?: "Strength"
                if (WorkoutSessionUi.isActive) return START_STICKY
                if (preferences.getBoolean(KEY_ACTIVE, false)) {
                    workoutKind = preferences.getString(KEY_KIND, kind) ?: kind
                    enterForeground(workoutKind)
                    restoreExistingWorkout()
                } else {
                    enterForeground(kind)
                    beginWorkout(kind)
                }
            }
            ACTION_PAUSE, ACTION_RESUME, ACTION_FINISH -> {
                if (WorkoutSessionUi.isActive) {
                    performCommand(intent.action!!)
                } else if (preferences.getBoolean(KEY_ACTIVE, false)) {
                    workoutKind = preferences.getString(KEY_KIND, "Strength") ?: "Strength"
                    enterForeground(workoutKind)
                    restoreExistingWorkout(intent.action)
                } else stopSelf()
            }
            else -> restoreExistingWorkout()
        }
        return START_STICKY
    }

    private fun performCommand(action: String) {
        when (action) {
            ACTION_PAUSE -> pauseWorkout()
            ACTION_RESUME -> resumeWorkout()
            ACTION_FINISH -> finishWorkout()
        }
    }

    private fun enterForeground(kind: String) {
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL)
        } else Notification.Builder(this)
        val built = notification.setContentTitle("Press On workout")
            .setContentText("Workout active · $kind")
            .setSmallIcon(android.R.drawable.ic_menu_myplaces)
            .setOngoing(true)
            .build()
        val isLocationWorkout = kind == "Run" || kind == "Walk"
        when {
            Build.VERSION.SDK_INT >= 34 -> {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or
                    if (isLocationWorkout) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
                startForeground(NOTIFICATION_ID, built, type)
            }
            Build.VERSION.SDK_INT >= 29 && isLocationWorkout ->
                startForeground(NOTIFICATION_ID, built, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else -> startForeground(NOTIFICATION_ID, built)
        }
    }

    private fun beginWorkout(kind: String) {
        if (WorkoutSessionUi.isActive) return
        workoutKind = kind
        startedAt = System.currentTimeMillis()
        startedElapsedMs = SystemClock.elapsedRealtime()
        totalPausedMs = 0L
        pauseStartedMs = 0L
        heartRateBuckets.clear()
        locationSamples.clear()
        WorkoutSessionUi.kind = kind
        WorkoutSessionUi.elapsedSeconds = 0L
        WorkoutSessionUi.heartRate = null
        WorkoutSessionUi.isPaused = false
        WorkoutSessionUi.status = "Starting workout"

        val exerciseType = when (kind) {
            "Strength" -> ExerciseType.STRENGTH_TRAINING
            "Ride" -> ExerciseType.BIKING_STATIONARY
            "Run" -> ExerciseType.RUNNING
            "Walk" -> ExerciseType.WALKING
            else -> ExerciseType.EXERCISE_CLASS
        }
        val isLocationWorkout = kind == "Run" || kind == "Walk"
        val dataTypes = if (isLocationWorkout) {
            setOf(DataType.HEART_RATE_BPM, DataType.LOCATION)
        } else setOf(DataType.HEART_RATE_BPM)
        val config = ExerciseConfig.builder(exerciseType)
            .setDataTypes(dataTypes)
            .setIsGpsEnabled(isLocationWorkout)
            .build()

        exerciseClient.setUpdateCallback(updateCallback)
        serviceScope.launch {
            runCatching { exerciseClient.startExerciseAsync(config).await() }
                .onSuccess {
                    WorkoutSessionUi.isActive = true
                    WorkoutSessionUi.status = "Workout in progress"
                    saveSession()
                    sendLiveProgress()
                }
                .onFailure { error ->
                    WorkoutSessionUi.status = "Could not start workout: ${error.message ?: "try again"}"
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
        }
    }

    private fun pauseWorkout() {
        if (!WorkoutSessionUi.isActive || WorkoutSessionUi.isPaused) return
        serviceScope.launch {
            runCatching { exerciseClient.pauseExerciseAsync().await() }
                .onSuccess {
                    pauseStartedMs = SystemClock.elapsedRealtime()
                    WorkoutSessionUi.elapsedSeconds = activeElapsedSeconds(pauseStartedMs)
                    WorkoutSessionUi.isPaused = true
                    WorkoutSessionUi.status = "Workout paused"
                    saveSession()
                    sendLiveProgress()
                }
                .onFailure { WorkoutSessionUi.status = "Could not pause workout" }
        }
    }

    private fun resumeWorkout() {
        if (!WorkoutSessionUi.isActive || !WorkoutSessionUi.isPaused) return
        serviceScope.launch {
            runCatching { exerciseClient.resumeExerciseAsync().await() }
                .onSuccess {
                    if (pauseStartedMs > 0L) totalPausedMs += SystemClock.elapsedRealtime() - pauseStartedMs
                    pauseStartedMs = 0L
                    WorkoutSessionUi.isPaused = false
                    WorkoutSessionUi.status = "Workout in progress"
                    saveSession()
                    sendLiveProgress()
                }
                .onFailure { WorkoutSessionUi.status = "Could not resume workout" }
        }
    }

    private fun finishWorkout() {
        if (!WorkoutSessionUi.isActive) return
        serviceScope.launch {
            runCatching { exerciseClient.endExerciseAsync().await() }
            WorkoutSessionUi.elapsedSeconds = if (WorkoutSessionUi.isPaused) {
                activeElapsedSeconds(pauseStartedMs)
            } else activeElapsedSeconds()
            WorkoutSessionUi.isActive = false
            WorkoutSessionUi.isPaused = false
            WorkoutSessionUi.status = "Saving workout"
            val finishedAt = startedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            runCatching { sendFinishedWorkout(finishedAt) }
            runCatching { exerciseClient.clearUpdateCallbackAsync(updateCallback).await() }
            WorkoutSessionUi.status = "Workout saved"
            clearSavedSession()
            sendLiveEnded()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun activeElapsedSeconds(now: Long = SystemClock.elapsedRealtime()): Long =
        ((now - startedElapsedMs - totalPausedMs).coerceAtLeast(0L) / 1_000L)

    private suspend fun sendLiveProgress() {
        runCatching {
            val data = PutDataMapRequest.create("/workout/live").apply {
                dataMap.putBoolean("isLive", true)
                dataMap.putBoolean("isPaused", WorkoutSessionUi.isPaused)
                dataMap.putLong("startedAt", startedAt)
                dataMap.putLong("elapsedSeconds", WorkoutSessionUi.elapsedSeconds)
                dataMap.putInt("currentHeartRate", WorkoutSessionUi.heartRate ?: 0)
                dataMap.putString("kind", workoutKind)
                dataMap.putLong("updatedAt", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(this@WorkoutRecordingService).putDataItem(data).await()
        }
    }

    private suspend fun sendLiveEnded() {
        runCatching {
            val data = PutDataMapRequest.create("/workout/live").apply {
                dataMap.putBoolean("isLive", false)
                dataMap.putLong("updatedAt", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(this@WorkoutRecordingService).putDataItem(data).await()
        }
    }

    private suspend fun sendFinishedWorkout(start: Long) {
        val heartRates = heartRateBuckets.map { (second, values) -> second to (values.first / values.second) }
        val average = heartRates.map { it.second }.average().toInt().takeIf { heartRates.isNotEmpty() }
            ?: (WorkoutSessionUi.heartRate ?: 0)
        val data = PutDataMapRequest.create("/workout/finished").apply {
            dataMap.putString("id", UUID.randomUUID().toString())
            dataMap.putString("kind", workoutKind)
            dataMap.putLong("startedAt", start)
            dataMap.putLong("durationSeconds", WorkoutSessionUi.elapsedSeconds)
            dataMap.putInt("averageHeartRate", average)
            dataMap.putIntegerArrayList("heartRateSeconds", ArrayList(heartRates.map { it.first }))
            dataMap.putIntegerArrayList("heartRateBpm", ArrayList(heartRates.map { it.second }))
            dataMap.putIntegerArrayList("locationSeconds", ArrayList(locationSamples.values.map { it.seconds }))
            dataMap.putStringArrayList("locationCoordinates", ArrayList(locationSamples.values.map { "${it.latitude},${it.longitude}" }))
            dataMap.putLong("updatedAt", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(this).putDataItem(data).await()
    }

    private fun saveSession() {
        if (!WorkoutSessionUi.isActive) return
        val heartRates = JSONArray().apply {
            heartRateBuckets.forEach { (second, values) ->
                put(JSONObject().put("seconds", second).put("total", values.first).put("count", values.second))
            }
        }
        val locations = JSONArray().apply {
            locationSamples.values.forEach { sample ->
                put(JSONObject().put("seconds", sample.seconds).put("latitude", sample.latitude).put("longitude", sample.longitude))
            }
        }
        preferences.edit().putBoolean(KEY_ACTIVE, true).putString(KEY_KIND, workoutKind)
            .putLong(KEY_STARTED_AT, startedAt)
            .putLong(KEY_ELAPSED, WorkoutSessionUi.elapsedSeconds)
            .putBoolean(KEY_PAUSED, WorkoutSessionUi.isPaused)
            .putString(KEY_HEART_RATES, heartRates.toString())
            .putString(KEY_LOCATIONS, locations.toString())
            .apply()
    }

    private fun clearSavedSession() {
        preferences.edit().clear().apply()
        heartRateBuckets.clear()
        locationSamples.clear()
    }

    private fun restoreExistingWorkout(commandAfterRestore: String? = null) {
        if (!preferences.getBoolean(KEY_ACTIVE, false)) {
            stopSelf()
            return
        }
        workoutKind = preferences.getString(KEY_KIND, "Strength") ?: "Strength"
        enterForeground(workoutKind)
        serviceScope.launch {
            runCatching { exerciseClient.getCurrentExerciseInfoAsync().await() }
                .onSuccess {
                    startedAt = preferences.getLong(KEY_STARTED_AT, System.currentTimeMillis())
                    WorkoutSessionUi.elapsedSeconds = preferences.getLong(KEY_ELAPSED, 0L)
                    startedElapsedMs = SystemClock.elapsedRealtime() - WorkoutSessionUi.elapsedSeconds * 1_000L
                    totalPausedMs = 0L
                    WorkoutSessionUi.kind = workoutKind
                    WorkoutSessionUi.isPaused = preferences.getBoolean(KEY_PAUSED, false)
                    pauseStartedMs = if (WorkoutSessionUi.isPaused) SystemClock.elapsedRealtime() else 0L
                    WorkoutSessionUi.isActive = true
                    WorkoutSessionUi.status = if (WorkoutSessionUi.isPaused) "Workout paused" else "Workout in progress"
                    restoreSamples()
                    exerciseClient.setUpdateCallback(updateCallback)
                    sendLiveProgress()
                    commandAfterRestore?.let(::performCommand)
                }
                .onFailure {
                    clearSavedSession()
                    WorkoutSessionUi.isActive = false
                    WorkoutSessionUi.isPaused = false
                    WorkoutSessionUi.status = "Workout is no longer active"
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
        }
    }

    private fun restoreSamples() {
        heartRateBuckets.clear()
        val hearts = JSONArray(preferences.getString(KEY_HEART_RATES, "[]"))
        for (index in 0 until hearts.length()) {
            val sample = hearts.getJSONObject(index)
            heartRateBuckets[sample.getInt("seconds")] = sample.getInt("total") to sample.getInt("count")
        }
        locationSamples.clear()
        val locations = JSONArray(preferences.getString(KEY_LOCATIONS, "[]"))
        for (index in 0 until locations.length()) {
            val sample = locations.getJSONObject(index)
            val second = sample.getInt("seconds")
            locationSamples[second] = WatchLocationSample(second, sample.getDouble("latitude"), sample.getDouble("longitude"))
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Workout tracking", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.stride.workouts.wear.action.START"
        const val ACTION_PAUSE = "com.stride.workouts.wear.action.PAUSE"
        const val ACTION_RESUME = "com.stride.workouts.wear.action.RESUME"
        const val ACTION_FINISH = "com.stride.workouts.wear.action.FINISH"
        const val EXTRA_KIND = "kind"
        private const val CHANNEL = "workout_recording"
        private const val NOTIFICATION_ID = 27
        private const val PREFERENCES = "active_watch_workout"
        private const val KEY_ACTIVE = "active"
        private const val KEY_KIND = "kind"
        private const val KEY_STARTED_AT = "started_at"
        private const val KEY_ELAPSED = "elapsed_seconds"
        private const val KEY_PAUSED = "paused"
        private const val KEY_HEART_RATES = "heart_rates"
        private const val KEY_LOCATIONS = "locations"

        fun start(context: Context, kind: String) {
            val intent = Intent(context, WorkoutRecordingService::class.java)
                .setAction(ACTION_START).putExtra(EXTRA_KIND, kind)
            context.startForegroundService(intent)
        }

        fun command(context: Context, action: String) {
            context.startForegroundService(Intent(context, WorkoutRecordingService::class.java).setAction(action))
        }
    }
}

private data class WatchLocationSample(val seconds: Int, val latitude: Double, val longitude: Double)
