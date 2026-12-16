package com.stride.workouts

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Small local-only store so workout history is still available without an account or network. */
class WorkoutDatabase(context: Context) : SQLiteOpenHelper(context, "stride.db", null, 4) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE workouts (
            id TEXT PRIMARY KEY NOT NULL,
            kind TEXT NOT NULL,
            started_at INTEGER NOT NULL,
            duration_seconds INTEGER NOT NULL,
            average_heart_rate INTEGER,
            calories INTEGER,
            output INTEGER,
            distance TEXT,
            instructor TEXT
        )""")
        db.execSQL("CREATE TABLE heart_rate_samples (workout_id TEXT NOT NULL, seconds INTEGER NOT NULL, bpm INTEGER NOT NULL, PRIMARY KEY(workout_id, seconds), FOREIGN KEY(workout_id) REFERENCES workouts(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE location_samples (workout_id TEXT NOT NULL, seconds INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL, PRIMARY KEY(workout_id, seconds), FOREIGN KEY(workout_id) REFERENCES workouts(id) ON DELETE CASCADE)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE workouts ADD COLUMN calories INTEGER")
            db.execSQL("ALTER TABLE workouts ADD COLUMN output INTEGER")
            db.execSQL("ALTER TABLE workouts ADD COLUMN distance TEXT")
            db.execSQL("ALTER TABLE workouts ADD COLUMN instructor TEXT")
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE TABLE heart_rate_samples (workout_id TEXT NOT NULL, seconds INTEGER NOT NULL, bpm INTEGER NOT NULL, PRIMARY KEY(workout_id, seconds), FOREIGN KEY(workout_id) REFERENCES workouts(id) ON DELETE CASCADE)")
        }
        if (oldVersion < 4) db.execSQL("CREATE TABLE location_samples (workout_id TEXT NOT NULL, seconds INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL, PRIMARY KEY(workout_id, seconds), FOREIGN KEY(workout_id) REFERENCES workouts(id) ON DELETE CASCADE)")
    }

    fun insert(workout: Workout) {
        val values = ContentValues().apply {
            put("id", workout.id); put("kind", workout.kind); put("started_at", workout.startedAt)
            put("duration_seconds", workout.durationSeconds); workout.averageHeartRate?.let { put("average_heart_rate", it) }
            workout.calories?.let { put("calories", it) }; workout.output?.let { put("output", it) }
            workout.distance?.let { put("distance", it) }; workout.instructor?.let { put("instructor", it) }
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val inserted = db.insertWithOnConflict("workouts", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted != -1L) { insertHeartRateSamples(db, workout); insertLocationSamples(db, workout) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun deleteWorkout(id: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("heart_rate_samples", "workout_id = ?", arrayOf(id))
            db.delete("location_samples", "workout_id = ?", arrayOf(id))
            db.delete("workouts", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun readAll(): List<Workout> = readableDatabase.rawQuery(
        "SELECT id, kind, started_at, duration_seconds, average_heart_rate, calories, output, distance, instructor FROM workouts ORDER BY started_at DESC", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Workout(
                id = cursor.getString(0), kind = cursor.getString(1), startedAt = cursor.getLong(2),
                durationSeconds = cursor.getLong(3), averageHeartRate = if (cursor.isNull(4)) null else cursor.getInt(4),
                calories = if (cursor.isNull(5)) null else cursor.getInt(5),
                output = if (cursor.isNull(6)) null else cursor.getInt(6),
                distance = if (cursor.isNull(7)) null else cursor.getString(7),
                instructor = if (cursor.isNull(8)) null else cursor.getString(8),
                heartRateSamples = readHeartRateSamples(cursor.getString(0)),
                locationSamples = readLocationSamples(cursor.getString(0))
            ))
        }
    }

    private fun insertHeartRateSamples(db: SQLiteDatabase, workout: Workout) {
        workout.heartRateSamples.forEach { sample ->
            val values = ContentValues().apply {
                put("workout_id", workout.id); put("seconds", sample.seconds); put("bpm", sample.bpm)
            }
            db.insertWithOnConflict("heart_rate_samples", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    private fun readHeartRateSamples(workoutId: String): List<HeartRateSample> = readableDatabase.rawQuery(
        "SELECT seconds, bpm FROM heart_rate_samples WHERE workout_id = ? ORDER BY seconds", arrayOf(workoutId)
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(HeartRateSample(cursor.getInt(0), cursor.getInt(1))) }
    }

    private fun insertLocationSamples(db: SQLiteDatabase, workout: Workout) {
        workout.locationSamples.forEach { sample ->
            val values = ContentValues().apply {
                put("workout_id", workout.id); put("seconds", sample.seconds)
                put("latitude", sample.latitude); put("longitude", sample.longitude)
            }
            db.insertWithOnConflict("location_samples", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    private fun readLocationSamples(workoutId: String): List<LocationSample> = readableDatabase.rawQuery(
        "SELECT seconds, latitude, longitude FROM location_samples WHERE workout_id = ? ORDER BY seconds", arrayOf(workoutId)
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(LocationSample(cursor.getInt(0), cursor.getDouble(1), cursor.getDouble(2))) }
    }
}
