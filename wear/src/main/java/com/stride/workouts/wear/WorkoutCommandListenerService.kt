package com.stride.workouts.wear

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Receives phone controls and forwards them to the recorder that owns the session. */
class WorkoutCommandListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != CONTROL_PATH) return
        val action = messageEvent.data.toString(Charsets.UTF_8)
        if (action in setOf(
                WorkoutRecordingService.ACTION_PAUSE,
                WorkoutRecordingService.ACTION_RESUME,
                WorkoutRecordingService.ACTION_FINISH
            )) {
            WorkoutRecordingService.command(this, action)
        }
    }

    companion object {
        const val CONTROL_PATH = "/workout/control"
    }
}
