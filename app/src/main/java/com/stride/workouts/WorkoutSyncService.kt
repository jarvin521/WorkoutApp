package com.stride.workouts

import android.os.Handler
import android.os.Looper
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

class WorkoutSyncService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        WorkoutStore.initialize(applicationContext)
        val mainHandler = Handler(Looper.getMainLooper())

        events.filter { it.type == DataEvent.TYPE_CHANGED }.forEach { event ->
            val path = event.dataItem.uri.path
            val data = DataMapItem.fromDataItem(event.dataItem).dataMap

            if (path == "/workout/live") {
                val isLive = data.getBoolean("isLive")
                val state = if (isLive) LiveWorkoutState(
                    isLive = true,
                    isPaused = data.getBoolean("isPaused"),
                    startedAt = data.getLong("startedAt"),
                    elapsedSeconds = data.getLong("elapsedSeconds"),
                    currentHeartRate = data.getInt("currentHeartRate").takeIf { it > 0 },
                    kind = data.getString("kind") ?: "Workout"
                ) else null
                mainHandler.post {
                    WorkoutStore.liveWorkoutState.value = state
                }
            } else if (path == "/workout/finished") {
                val seconds = data.getIntegerArrayList("heartRateSeconds") ?: arrayListOf()
                val bpm = data.getIntegerArrayList("heartRateBpm") ?: arrayListOf()
                val locationSeconds = data.getIntegerArrayList("locationSeconds") ?: arrayListOf()
                val coordinates = data.getStringArrayList("locationCoordinates") ?: arrayListOf()
                val workout = Workout(
                    id = data.getString("id") ?: return@forEach,
                    kind = data.getString("kind") ?: "Workout",
                    startedAt = data.getLong("startedAt"),
                    durationSeconds = data.getLong("durationSeconds"),
                    averageHeartRate = data.getInt("averageHeartRate").takeIf { it > 0 },
                    calories = data.getInt("calories").takeIf { it > 0 },
                    heartRateSamples = seconds.indices.mapNotNull { index ->
                        val value = bpm.getOrNull(index) ?: return@mapNotNull null
                        HeartRateSample(seconds[index], value)
                    },
                    locationSamples = locationSeconds.indices.mapNotNull { index ->
                        val coordinate = coordinates.getOrNull(index) ?: return@mapNotNull null
                        val lat = coordinate.substringBefore(',').toDoubleOrNull() ?: return@mapNotNull null
                        val lon = coordinate.substringAfter(',', "").toDoubleOrNull() ?: return@mapNotNull null
                        LocationSample(locationSeconds[index], lat, lon)
                    }
                )
                mainHandler.post {
                    WorkoutStore.add(workout)
                    WorkoutStore.liveWorkoutState.value = null
                }
            }
        }
    }
}
