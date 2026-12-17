package com.stride.workouts

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import java.util.UUID
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.annotations.MarkerOptions
import androidx.compose.ui.viewinterop.AndroidView

private val WorkoutKinds = listOf("Strength", "Ride", "Run", "Walk", "Cardio")
private val Navy = Color(0xFF101A33)
private val Gold = Color(0xFFD6AE54)

data class Workout(
    val id: String,
    val kind: String,
    val startedAt: Long,
    val durationSeconds: Long,
    val averageHeartRate: Int?,
    val calories: Int? = null,
    val output: Int? = null,
    val distance: String? = null,
    val instructor: String? = null,
    val heartRateSamples: List<HeartRateSample> = emptyList(),
    val locationSamples: List<LocationSample> = emptyList()
)

data class HeartRateSample(val seconds: Int, val bpm: Int)
data class LocationSample(val seconds: Int, val latitude: Double, val longitude: Double)

data class LiveWorkoutState(
    val isLive: Boolean,
    val isPaused: Boolean,
    val startedAt: Long,
    val elapsedSeconds: Long,
    val currentHeartRate: Int?,
    val kind: String = "Workout"
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        WorkoutStore.initialize(applicationContext)
        WorkoutBackup.ensureDailySchedule(applicationContext)
        setContent { PressOnApp() }
    }
}

@Composable
private fun PressOnApp() {
    val workouts = WorkoutStore.workouts
    val liveState by remember { WorkoutStore.liveWorkoutState }
    var selected by remember { mutableStateOf("History") }
    var selectedWorkout by remember { mutableStateOf<Workout?>(null) }
    var showAddWorkoutDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var watchStartMessage by remember { mutableStateOf<String?>(null) }
    var workoutControlMessage by remember { mutableStateOf<String?>(null) }
    val backupPreferences = remember(context) { context.getSharedPreferences(WorkoutBackup.PREFS, android.content.Context.MODE_PRIVATE) }
    var backupUri by remember { mutableStateOf(backupPreferences.getString(WorkoutBackup.URI_KEY, null)) }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    val pages = listOf("History", "Achievements", "Track")
    val backupDestinationPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                WorkoutBackup.schedule(context, uri)
                backupUri = uri.toString()
                WorkoutBackup.backupNow(context)
                backupMessage = "Backup file saved. The first backup is queued."
            }.onFailure { backupMessage = "Couldn't save access to that location. Choose another backup file." }
        }
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("Couldn't open that backup file.")
                        WorkoutBackup.decode(json)
                    }
                }.onSuccess { restored ->
                    val initialCount = workouts.size
                    restored.forEach(WorkoutStore::add)
                    backupMessage = "Restored ${workouts.size - initialCount} workouts. Existing workouts were kept."
                }.onFailure { error ->
                    backupMessage = "Restore failed: ${error.message ?: "invalid backup file"}"
                }
            }
        }
    }
    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Gold, onPrimary = Color.White, background = Color(0xFFF5F3ED), surface = Color.White)) {
        Scaffold(containerColor = Color(0xFFF6F5F1), bottomBar = {
            NavigationBar(containerColor = Color.White) {
                listOf("History", "Achievements", "Track").forEach { tab ->
                    NavigationBarItem(selected = selected == tab, onClick = { selected = tab },
                        icon = { Text(when (tab) { "History" -> "H"; "Achievements" -> "★"; else -> "+" }) }, label = { Text(tab) })
                }
            }
        }) { padding ->
            Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                liveState?.let { state ->
                    LiveWorkoutBanner(
                        state = state,
                        message = workoutControlMessage,
                        onControl = { action ->
                            workoutControlMessage = "Sending command to your watch…"
                            scope.launch {
                                workoutControlMessage = runCatching {
                                    val watch = Wearable.getNodeClient(context).connectedNodes.await().firstOrNull()
                                        ?: error("No connected Wear OS watch was found.")
                                    Wearable.getMessageClient(context).sendMessage(watch.id, "/workout/control", action.toByteArray()).await()
                                    if (action.endsWith("FINISH")) "Finish sent to your watch." else "Workout control sent to your watch."
                                }.getOrElse { "Couldn't control the workout: ${it.message ?: "check that your watch is connected"}" }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp)
                    )
                }
                Box(modifier = Modifier.weight(1f).pointerInput(Unit) {
                    var totalDrag = 0f
                    var changedPage = false
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, dragAmount ->
                            totalDrag += dragAmount
                            if (!changedPage && abs(totalDrag) > 64f) {
                                val currentIndex = pages.indexOf(selected).coerceAtLeast(0)
                                val nextIndex = (currentIndex + if (totalDrag < 0) 1 else -1).coerceIn(pages.indices)
                                if (nextIndex != currentIndex) selected = pages[nextIndex]
                                changedPage = true
                            }
                        },
                        onDragEnd = { totalDrag = 0f; changedPage = false },
                        onDragCancel = { totalDrag = 0f; changedPage = false }
                    )
                }) {
                    when (selected) {
                        "History" -> HistoryScreen(
                            workouts,
                            onWorkoutClick = { selectedWorkout = it },
                            onAddWorkout = { showAddWorkoutDialog = true },
                            backupUri = backupUri,
                            backupMessage = backupMessage,
                            onChooseBackup = { backupDestinationPicker.launch("PressOn-backup.json") },
                            onBackupNow = {
                                WorkoutBackup.backupNow(context)
                                backupMessage = "Backup queued; it will run on an unmetered Wi-Fi connection."
                            },
                            onRestore = { restorePicker.launch(arrayOf("application/json", "text/*")) },
                            onStopBackups = {
                                WorkoutBackup.stop(context)
                                backupUri = null
                                backupMessage = "Automatic backups are off."
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        "Achievements" -> AchievementsScreen(workouts, modifier = Modifier.fillMaxSize())
                        else -> TrackScreen(
                            liveState = liveState,
                            startMessage = watchStartMessage,
                            onStartWorkout = { kind ->
                                watchStartMessage = "Connecting to your watch…"
                                scope.launch {
                                    watchStartMessage = runCatching {
                                        val watch = Wearable.getNodeClient(context).connectedNodes.await().firstOrNull()
                                            ?: error("No connected Wear OS watch was found.")
                                        val uri = Uri.Builder().scheme("presson").authority("workout").appendPath("start")
                                            .appendQueryParameter("kind", kind).build()
                                        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                                        RemoteActivityHelper(context).startRemoteActivity(intent, watch.id).await()
                                        "Opening $kind on your watch and starting heart-rate tracking…"
                                    }.getOrElse { "Couldn't start on your watch: ${it.message ?: "check that it is connected and Press On is installed"}" }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        selectedWorkout?.let { workout ->
            WorkoutDetailsDialog(
                workout = workout,
                onDismiss = { selectedWorkout = null },
                onDelete = {
                    WorkoutStore.deleteWorkout(workout.id)
                    selectedWorkout = null
                }
            )
        }
        if (showAddWorkoutDialog) {
            AddWorkoutDialog(
                onDismiss = { showAddWorkoutDialog = false },
                onSave = { workout ->
                    WorkoutStore.add(workout)
                    showAddWorkoutDialog = false
                }
            )
        }
    }
}

@Composable
private fun LiveWorkoutBanner(state: LiveWorkoutState, message: String?, onControl: (String) -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (state.isPaused) Color(0xFFFFF8E1) else Color(0xFFE8F5E9)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.isPaused) "WORKOUT PAUSED" else "LIVE WORKOUT", fontWeight = FontWeight.Bold, color = if (state.isPaused) Gold else Navy, style = MaterialTheme.typography.labelSmall)
                Text(state.kind, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                val mins = state.elapsedSeconds / 60
                val secs = state.elapsedSeconds % 60
                Text("%02d:%02d".format(mins, secs), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                state.currentHeartRate?.let { bpm ->
                    Text("♥ $bpm bpm", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color(0xFFB44B4B))
                } ?: Text("♥ -- bpm", style = MaterialTheme.typography.titleLarge, color = Color.Gray)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.isPaused) {
                    Button(onClick = { onControl("com.stride.workouts.wear.action.RESUME") }, modifier = Modifier.weight(1f)) { Text("Resume") }
                } else {
                    Button(onClick = { onControl("com.stride.workouts.wear.action.PAUSE") }, modifier = Modifier.weight(1f)) { Text("Pause") }
                }
                Button(onClick = { onControl("com.stride.workouts.wear.action.FINISH") }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Navy)) { Text("Finish workout") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Color.Gray) }
        }
    }
}

@Composable
private fun PressOnTitleCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Navy)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.winged_lion),
                contentDescription = "Press On winged lion",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(66.dp).clip(RoundedCornerShape(16.dp))
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text("Press On", color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("Your workout journey", color = Gold, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun MonthWorkoutCalendar(workouts: List<Workout>, onWorkoutClick: (Workout) -> Unit) {
    var displayedMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf<LocalDate?>(null) }
    val workoutDates = workouts.map { Instant.ofEpochMilli(it.startedAt).atZone(ZoneId.systemDefault()).toLocalDate() }.toSet()
    val firstDay = displayedMonth.atDay(1)
    val leadingDays = firstDay.dayOfWeek.value % 7 // Sunday is the first column.
    val calendarDays = (0 until 42).map { firstDay.plusDays((it - leadingDays).toLong()) }
    val today = LocalDate.now()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("WORKOUT CALENDAR", color = Gold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = { displayedMonth = displayedMonth.minusMonths(1) }) {
                    Text("‹", color = Navy, style = MaterialTheme.typography.headlineMedium)
                }
                Text(displayedMonth.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()) + " ${displayedMonth.year}",
                    color = Navy, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                IconButton(onClick = { if (displayedMonth < YearMonth.now()) displayedMonth = displayedMonth.plusMonths(1) }, enabled = displayedMonth < YearMonth.now()) {
                    Text("›", color = if (displayedMonth < YearMonth.now()) Navy else Color.LightGray, style = MaterialTheme.typography.headlineMedium)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("S", "M", "T", "W", "T", "F", "S").forEach { day ->
                    Text(day, modifier = Modifier.weight(1f), color = Color.Gray, style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            calendarDays.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { date ->
                        val inMonth = YearMonth.from(date) == displayedMonth
                        val completed = inMonth && date in workoutDates
                        Box(
                            Modifier.weight(1f).aspectRatio(1f).padding(2.dp)
                                .clip(CircleShape)
                                .background(if (completed) Gold else Color.Transparent)
                                .clickable { selectedDate = date },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                date.dayOfMonth.toString(),
                                color = when {
                                    completed -> Navy
                                    !inMonth -> Color.LightGray
                                    date == today -> Navy
                                    else -> Color.DarkGray
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (completed || date == today) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).background(Gold, CircleShape))
                Text("Workout completed", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    selectedDate?.let { date ->
        val dayWorkouts = workouts.filter {
            Instant.ofEpochMilli(it.startedAt).atZone(ZoneId.systemDefault()).toLocalDate() == date
        }.sortedBy { it.startedAt }
        AlertDialog(
            onDismissRequest = { selectedDate = null },
            title = { Text(date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d"))) },
            text = {
                if (dayWorkouts.isEmpty()) {
                    Text("No workouts recorded on this day.", color = Color.Gray)
                } else {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        dayWorkouts.forEach { workout ->
                            val workoutTime = Instant.ofEpochMilli(workout.startedAt).atZone(ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("h:mm a"))
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFFF5F3ED))
                                    .clickable {
                                        selectedDate = null
                                        onWorkoutClick(workout)
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(workout.kind, color = Navy, fontWeight = FontWeight.SemiBold)
                                    Text(workoutTime, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                }
                                Text("${workout.durationSeconds / 60} min", color = Navy, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedDate = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun HistoryScreen(
    workouts: List<Workout>,
    onWorkoutClick: (Workout) -> Unit,
    onAddWorkout: () -> Unit,
    backupUri: String?,
    backupMessage: String?,
    onChooseBackup: () -> Unit,
    onBackupNow: () -> Unit,
    onRestore: () -> Unit,
    onStopBackups: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier = modifier.fillMaxSize().padding(horizontal = 22.dp), contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            PressOnTitleCard()
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("YOUR WORKOUTS", style = MaterialTheme.typography.labelLarge, color = Color.Gray)
                TextButton(onClick = onAddWorkout) { Text("+ Add workout", color = Navy, fontWeight = FontWeight.SemiBold) }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("${workouts.size}", "workouts", Modifier.weight(1f))
                StatCard("${workouts.sumOf { it.durationSeconds } / 3600}", "hours", Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            StreakCard(StreakSummary.from(workouts))
            Spacer(Modifier.height(16.dp))
            MonthWorkoutCalendar(workouts, onWorkoutClick)
            Spacer(Modifier.height(16.dp))
            WorkoutBackupCard(backupUri, backupMessage, onChooseBackup, onBackupNow, onRestore, onStopBackups)
            Spacer(Modifier.height(20.dp))
            Text("RECENT", style = MaterialTheme.typography.labelLarge, color = Color.Gray, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
        }
        if (workouts.isEmpty()) item { Text("Your workouts will show up here. Start one on your phone or watch.", color = Color.Gray) }
        items(workouts.sortedByDescending { it.startedAt }) { workout -> WorkoutCard(workout, onClick = { onWorkoutClick(workout) }) }
    }
}

@Composable
private fun WorkoutBackupCard(
    backupUri: String?,
    backupMessage: String?,
    onChooseBackup: () -> Unit,
    onBackupNow: () -> Unit,
    onRestore: () -> Unit,
    onStopBackups: () -> Unit
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences(WorkoutBackup.PREFS, android.content.Context.MODE_PRIVATE) }
    var lastBackupMillis by remember { mutableStateOf(preferences.getLong(WorkoutBackup.LAST_SUCCESS_KEY, 0L)) }
    var lastError by remember { mutableStateOf(preferences.getString(WorkoutBackup.ERROR_KEY, null)) }
    LaunchedEffect(backupUri) {
        while (backupUri != null) {
            lastBackupMillis = preferences.getLong(WorkoutBackup.LAST_SUCCESS_KEY, 0L)
            lastError = preferences.getString(WorkoutBackup.ERROR_KEY, null)
            delay(4_000)
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("BACKUP", color = Gold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(
                if (backupUri == null) "Choose a Drive file to store regular backups."
                else "Automatic backups are scheduled daily for 2 AM and run when the phone has an unmetered connection, usually Wi-Fi. Android may delay them if those conditions are not met.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
            if (lastBackupMillis > 0L) {
                val lastBackup = Instant.ofEpochMilli(lastBackupMillis).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MMM d, h:mm a"))
                Text("Last successful backup: $lastBackup", style = MaterialTheme.typography.bodySmall)
            } else if (backupUri != null) {
                Text("No backup has completed yet.", style = MaterialTheme.typography.bodySmall)
            }
            lastError?.let { Text("Backup issue: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            backupMessage?.let { Text(it, color = Navy, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = onChooseBackup, modifier = Modifier.fillMaxWidth()) {
                Text(if (backupUri == null) "Choose Drive backup file" else "Change backup file")
            }
            if (backupUri != null) {
                OutlinedButton(onClick = onBackupNow, modifier = Modifier.fillMaxWidth()) { Text("Back up now") }
                TextButton(onClick = onStopBackups, modifier = Modifier.align(Alignment.End)) { Text("Turn off automatic backup") }
            }
            TextButton(onClick = onRestore, modifier = Modifier.align(Alignment.End)) { Text("Restore from backup") }
        }
    }
}

@Composable
private fun StatCard(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier.background(Color.White, RoundedCornerShape(18.dp)).padding(18.dp)) {
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(label, color = Color.Gray)
    }
}

@Composable
private fun WorkoutCard(workout: Workout, onClick: () -> Unit) {
    val date = Instant.ofEpochMilli(workout.startedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a"))
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(18.dp)) {
        Text(workout.kind, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(date, color = Color.Gray)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Text("${workout.durationSeconds / 60} min")
            workout.averageHeartRate?.let { Text("♥ $it bpm", color = Color(0xFFB44B4B)) }
        }
        val details = listOfNotNull(
            workout.calories?.let { "$it cal" },
            workout.output?.let { "$it kJ" },
            workout.distance?.let { "$it mi" },
            workout.instructor
        )
        if (details.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(details.joinToString(" · "), color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
        if (workout.heartRateSamples.isNotEmpty() || workout.locationSamples.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                when {
                    workout.heartRateSamples.isNotEmpty() && workout.locationSamples.isNotEmpty() -> "View heart-rate chart and route"
                    workout.locationSamples.isNotEmpty() -> "View route"
                    else -> "View heart-rate chart"
                },
                color = Navy,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun AddWorkoutDialog(onDismiss: () -> Unit, onSave: (Workout) -> Unit) {
    val context = LocalContext.current
    var kind by remember { mutableStateOf(WorkoutKinds.first()) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var time by remember { mutableStateOf(LocalTime.now().withSecond(0).withNano(0)) }
    var durationText by remember { mutableStateOf("30") }
    var averageHeartRateText by remember { mutableStateOf("") }
    var caloriesText by remember { mutableStateOf("") }
    var validationMessage by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 18.dp).heightIn(max = 650.dp),
            shape = RoundedCornerShape(26.dp),
            color = Color.White,
            tonalElevation = 10.dp
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ADD A WORKOUT", color = Gold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text("Log a past workout", color = Navy, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    Text("It will count toward your history, streaks, and achievements.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("WORKOUT TYPE", color = Navy, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(WorkoutKinds) { option ->
                            FilterChip(
                                selected = kind == option,
                                onClick = { kind = option },
                                label = { Text(option) },
                                leadingIcon = { WorkoutTypeIcon(option, if (kind == option) Navy else Gold) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Gold, selectedLabelColor = Navy, containerColor = Color(0xFFF5F3ED), labelColor = Navy)
                            )
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            DatePickerDialog(context, { _, year, month, day -> date = LocalDate.of(year, month + 1, day) }, date.year, date.monthValue - 1, date.dayOfMonth)
                                .apply { datePicker.maxDate = System.currentTimeMillis() }
                                .show()
                        },
                        modifier = Modifier.weight(1f).height(68.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.Start) {
                            Text("DATE", color = Color.Gray, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            Text(date.format(DateTimeFormatter.ofPattern("EEE, MMM d")), color = Navy, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            TimePickerDialog(context, { _, hour, minute -> time = LocalTime.of(hour, minute) }, time.hour, time.minute, DateFormat.is24HourFormat(context)).show()
                        },
                        modifier = Modifier.weight(1f).height(68.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.Start) {
                            Text("TIME", color = Color.Gray, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            Text(time.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a")), color = Navy, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                OutlinedTextField(
                    value = durationText,
                    onValueChange = { durationText = it.filter(Char::isDigit); validationMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Duration (min)", maxLines = 1, softWrap = false) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = averageHeartRateText,
                        onValueChange = { averageHeartRateText = it.filter(Char::isDigit); validationMessage = null },
                        modifier = Modifier.weight(1f),
                        label = { Text("Avg HR", maxLines = 1, softWrap = false) },
                        suffix = { Text("bpm") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        value = caloriesText,
                        onValueChange = { caloriesText = it.filter(Char::isDigit); validationMessage = null },
                        modifier = Modifier.weight(1f),
                        label = { Text("Calories", maxLines = 1, softWrap = false) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp)
                    )
                }
                Text("Average heart rate and calories are optional.", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                validationMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Cancel", maxLines = 1, softWrap = false) }
                    Button(
                        onClick = {
                            val minutes = durationText.toIntOrNull()?.takeIf { it in 1..1440 }
                            val average = averageHeartRateText.toIntOrNull()
                            val calories = caloriesText.toIntOrNull()
                            when {
                                minutes == null -> validationMessage = "Enter a duration from 1 to 1,440 minutes."
                                averageHeartRateText.isNotBlank() && (average == null || average !in 30..240) -> validationMessage = "Enter an average heart rate from 30 to 240 bpm."
                                caloriesText.isNotBlank() && (calories == null || calories < 0) -> validationMessage = "Enter a valid calorie amount."
                                else -> onSave(
                                    Workout(
                                        id = UUID.randomUUID().toString(),
                                        kind = kind,
                                        startedAt = date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                                        durationSeconds = minutes * 60L,
                                        averageHeartRate = average,
                                        calories = calories
                                    )
                                )
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                    ) { Text("Save", maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

@Composable
private fun WorkoutDetailsDialog(workout: Workout, onDismiss: () -> Unit, onDelete: () -> Unit) {
    var showDeleteConfirmation by remember(workout.id) { mutableStateOf(false) }
    val samples = workout.heartRateSamples.sortedBy { it.seconds }
    val average = samples.map { it.bpm }.average().takeIf { samples.isNotEmpty() }?.toInt() ?: workout.averageHeartRate
    val best = samples.maxOfOrNull { it.bpm }
    val zoneLimits = listOf(118, 137, 155, 173)
    val zoneColors = listOf(Color(0xFF59BFA7), Color(0xFFA6C85B), Color(0xFFF4C542), Color(0xFFF47A1F), Color(0xFFDD5B55))
    val zoneSeconds = IntArray(5)
    samples.forEach { sample ->
        val zone = when {
            sample.bpm < zoneLimits[0] -> 0
            sample.bpm < zoneLimits[1] -> 1
            sample.bpm < zoneLimits[2] -> 2
            sample.bpm < zoneLimits[3] -> 3
            else -> 4
        }
        zoneSeconds[zone] += 5
    }
    val recordedSeconds = zoneSeconds.sum()
    val missingSeconds = (workout.durationSeconds - recordedSeconds).coerceAtLeast(0)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showDeleteConfirmation = true }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        title = { Text(workout.kind) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (samples.isEmpty()) {
                    Text("This workout has no heart-rate samples to chart.", color = Color.Gray)
                    average?.let { Text("Average heart rate: $it bpm") }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("HEART RATE", fontWeight = FontWeight.Bold)
                        Text("Best ${best} bpm · Avg ${average} bpm", color = Color.DarkGray)
                    }
                    HeartRateChart(samples, workout.durationSeconds)
                    Text("HEART RATE ZONES", fontWeight = FontWeight.Bold)
                    val zoneNames = listOf("Zone 1", "Zone 2", "Zone 3", "Zone 4", "Zone 5")
                    val ranges = listOf("<118 bpm", "118–136 bpm", "137–154 bpm", "155–172 bpm", "≥173 bpm")
                    zoneSeconds.indices.reversed().forEach { index ->
                        val seconds = zoneSeconds[index]
                        val percent = if (recordedSeconds == 0) 0 else seconds * 100 / recordedSeconds
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text(zoneNames[index])
                                    Text(ranges[index], color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                }
                                Text("$percent% (${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')})")
                            }
                            Box(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFFECEEF0), RoundedCornerShape(8.dp))) {
                                Box(Modifier.fillMaxWidth(percent / 100f).height(8.dp).background(zoneColors[index], RoundedCornerShape(8.dp)))
                            }
                        }
                    }
                    Text("${missingSeconds / 60}:${(missingSeconds % 60).toString().padStart(2, '0')} without heart-rate samples", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
                if (workout.locationSamples.isNotEmpty()) {
                    Text("ROUTE", fontWeight = FontWeight.Bold)
                    WorkoutRouteMap(workout.locationSamples)
                } else if (workout.kind == "Run" || workout.kind == "Walk") {
                    Text("No GPS route was recorded for this workout.", color = Color.Gray)
                }
            }
        }
    )
    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text("Delete this workout?") },
            text = { Text("This removes the workout and its heart-rate and route data. Your achievements and streaks will update automatically.") },
            dismissButton = { TextButton(onClick = { showDeleteConfirmation = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

@Composable
private fun WorkoutRouteMap(samples: List<LocationSample>) {
    val context = LocalContext.current
    val points = remember(samples) { samples.sortedBy { it.seconds }.map { LatLng(it.latitude, it.longitude) } }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(230.dp),
        factory = { ctx ->
            MapLibre.getInstance(ctx)
            MapView(ctx).apply {
                onCreate(null)
                onStart()
                onResume()
                getMapAsync { map: MapLibreMap ->
                    map.setStyle("https://tiles.openfreemap.org/styles/liberty") {
                        if (points.size >= 2) {
                            map.addPolyline(PolylineOptions().addAll(points).color(android.graphics.Color.rgb(214, 174, 84)).width(5f))
                            map.addMarker(MarkerOptions().position(points.first()).title("Start"))
                            map.addMarker(MarkerOptions().position(points.last()).title("Finish"))
                            val boundsBuilder = LatLngBounds.Builder()
                            points.forEach { boundsBuilder.include(it) }
                            val bounds = boundsBuilder.build()
                            map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 32))
                        } else if (points.size == 1) {
                            map.addMarker(MarkerOptions().position(points.first()).title("Workout Location"))
                            map.animateCamera(CameraUpdateFactory.newLatLngZoom(points.first(), 16.0))
                        }
                    }
                }
            }
        },
        update = { },
        onRelease = { it.onPause(); it.onStop(); it.onDestroy() }
    )
    Text("Map tiles © OpenStreetMap contributors · OpenFreeMap", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
}

@Composable
private fun HeartRateChart(samples: List<HeartRateSample>, durationSeconds: Long) {
    val minimum = ((samples.minOf { it.bpm } / 10) * 10 - 10).coerceAtLeast(0)
    val maximum = ((samples.maxOf { it.bpm } / 10) * 10 + 10).coerceAtLeast(minimum + 20)
    val lineColor = Color(0xFF566274)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${maximum} bpm", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
            Text("${minimum} bpm", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
        Canvas(Modifier.fillMaxWidth().height(190.dp)) {
            val left = 4.dp.toPx()
            val right = size.width - 4.dp.toPx()
            val top = 6.dp.toPx()
            val bottom = size.height - 4.dp.toPx()
            for (step in 0..4) {
                val y = top + (bottom - top) * step / 4
                drawLine(Color(0xFFD9DDE2), androidx.compose.ui.geometry.Offset(left, y), androidx.compose.ui.geometry.Offset(right, y), 1.dp.toPx())
            }
            val path = Path()
            samples.forEachIndexed { index, sample ->
                val x = left + (right - left) * (sample.seconds.toFloat() / durationSeconds.coerceAtLeast(1)).coerceIn(0f, 1f)
                val y = bottom - (bottom - top) * ((sample.bpm - minimum).toFloat() / (maximum - minimum)).coerceIn(0f, 1f)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, lineColor, style = Stroke(width = 2.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0 min", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
            Text("${durationSeconds / 60} min", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun TrackScreen(
    liveState: LiveWorkoutState?,
    startMessage: String?,
    onStartWorkout: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    TrackScreenContent(liveState, startMessage, onStartWorkout, modifier)
}

@Composable
private fun TrackScreenContent(liveState: LiveWorkoutState?, startMessage: String?, onStartWorkout: (String) -> Unit, modifier: Modifier = Modifier) {
    var kind by remember { mutableStateOf("Strength") }
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("TRACK A WORKOUT", style = MaterialTheme.typography.labelLarge, color = Gold, fontWeight = FontWeight.Bold)
        Text("Choose your workout.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (liveState?.isLive == true) {
            Text("${liveState.kind} is tracking on your watch", color = Navy, fontWeight = FontWeight.SemiBold)
            Text("%02d:%02d".format(liveState.elapsedSeconds / 60, liveState.elapsedSeconds % 60), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
            Text(liveState.currentHeartRate?.let { "♥ $it bpm" } ?: "Waiting for heart rate…", color = Color(0xFFB44B4B))
            Text("Use the controls above or your watch to manage this workout.", color = Color.Gray)
        } else {
            Text("WORKOUT TYPE", color = Gold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth().height(68.dp),
                shape = RoundedCornerShape(18.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Gold),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Navy)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(kind, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = Navy)
                        Text("Workout type", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    }
                    Text("CHANGE  ▾", style = MaterialTheme.typography.labelLarge, color = Navy, fontWeight = FontWeight.SemiBold)
                }
            }
            if (expanded) {
                Dialog(onDismissRequest = { expanded = false }) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        shape = RoundedCornerShape(26.dp),
                        color = Navy,
                        contentColor = Color.White,
                        tonalElevation = 8.dp
                    ) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                            Text("CHOOSE WORKOUT", color = Gold, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text("What are you doing today?", color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                            LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(WorkoutKinds) { option ->
                                    val selectedOption = option == kind
                                    Row(
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (selectedOption) Color.White.copy(alpha = 0.09f) else Color.Transparent)
                                            .clickable { kind = option; expanded = false }
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = selectedOption,
                                            onClick = { kind = option; expanded = false },
                                            colors = RadioButtonDefaults.colors(selectedColor = Gold, unselectedColor = Color.LightGray)
                                        )
                                        WorkoutTypeIcon(option, if (selectedOption) Gold else Color.White)
                                        Text(option, modifier = Modifier.weight(1f), color = if (selectedOption) Gold else Color.White, fontWeight = if (selectedOption) FontWeight.Bold else FontWeight.Medium)
                                        if (selectedOption) Text("SELECTED", color = Gold, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { onStartWorkout(kind) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("Start $kind on watch")
            }
            startMessage?.let { Text(it, color = if (it.startsWith("Couldn't")) MaterialTheme.colorScheme.error else Color.Gray) }
        }
    }
}

@Composable
private fun WorkoutTypeIcon(kind: String, color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val scale = size.minDimension / 24f
        fun point(x: Float, y: Float) = Offset(x * scale, y * scale)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = 2.2f) {
            drawLine(color, point(x1, y1), point(x2, y2), strokeWidth = width * scale, cap = StrokeCap.Round)
        }
        when (kind) {
            "Strength" -> {
                line(5f, 12f, 19f, 12f, 2.8f)
                line(5f, 8f, 5f, 16f, 3f)
                line(8f, 9f, 8f, 15f, 2.5f)
                line(19f, 8f, 19f, 16f, 3f)
                line(16f, 9f, 16f, 15f, 2.5f)
            }
            "Ride" -> {
                drawCircle(color, 4f * scale, point(6f, 17f), style = Stroke(width = 2f * scale))
                drawCircle(color, 4f * scale, point(18f, 17f), style = Stroke(width = 2f * scale))
                line(6f, 17f, 10f, 10f)
                line(10f, 10f, 14f, 17f)
                line(14f, 17f, 6f, 17f)
                line(10f, 10f, 18f, 17f)
                line(9f, 8f, 12f, 8f)
                line(17f, 14f, 20f, 14f)
            }
            "Run", "Walk" -> {
                drawCircle(color, 2.2f * scale, point(13f, 4.5f))
                line(12f, 7f, 10f, 13f)
                if (kind == "Run") {
                    line(11f, 9f, 6f, 12f)
                    line(11f, 9f, 17f, 8f)
                    line(10f, 13f, 6f, 20f)
                    line(10f, 13f, 17f, 18f)
                } else {
                    line(11f, 9f, 7f, 12f)
                    line(11f, 9f, 15f, 12f)
                    line(10f, 13f, 9f, 20f)
                    line(10f, 13f, 15f, 19f)
                }
            }
            else -> {
                val heart = Path().apply {
                    moveTo(12f * scale, 21f * scale)
                    cubicTo(9f * scale, 18f * scale, 3f * scale, 14f * scale, 3f * scale, 9f * scale)
                    cubicTo(3f * scale, 4f * scale, 9f * scale, 3f * scale, 12f * scale, 8f * scale)
                    cubicTo(15f * scale, 3f * scale, 21f * scale, 4f * scale, 21f * scale, 9f * scale)
                    cubicTo(21f * scale, 14f * scale, 15f * scale, 18f * scale, 12f * scale, 21f * scale)
                    close()
                }
                drawPath(heart, color)
            }
        }
    }
}

object WorkoutStore {
    val workouts = mutableStateListOf<Workout>()
    val liveWorkoutState = mutableStateOf<LiveWorkoutState?>(null)
    private var database: WorkoutDatabase? = null
    fun initialize(context: android.content.Context) {
        if (database != null) return
        database = WorkoutDatabase(context.applicationContext)
        workouts.addAll(database!!.readAll())
    }
    fun add(workout: Workout) {
        if (workouts.none { it.id == workout.id }) {
            database?.insert(workout)
            workouts.add(workout)
        }
    }

    fun deleteWorkout(id: String) {
        database?.deleteWorkout(id)
        workouts.removeAll { it.id == id }
    }
}

