package com.stride.workouts.wear

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

class WatchActivity : ComponentActivity() {
    private val workoutKinds = listOf("Strength", "Ride", "Run", "Walk", "Cardio")
    private var incomingStartKind by mutableStateOf<String?>(null)
    private var pendingKind: String? = null
    private var waitingForBackgroundSensors = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingStartKind = workoutKindFromIntent(intent)
        setContent {
            val active = WorkoutSessionUi.isActive
            val paused = WorkoutSessionUi.isPaused
            val kind = WorkoutSessionUi.kind
            val elapsed = WorkoutSessionUi.elapsedSeconds
            val heartRate = WorkoutSessionUi.heartRate
            val status = WorkoutSessionUi.status
            var selectedKind by remember { mutableStateOf("Strength") }
            var menuExpanded by remember { mutableStateOf(false) }

            val backgroundPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (!granted) {
                    WorkoutSessionUi.status = "Allow background heart-rate access to keep tracking while the screen sleeps"
                } else pendingKind?.let { WorkoutRecordingService.start(this@WatchActivity, it) }
                pendingKind = null
                waitingForBackgroundSensors = false
            }
            val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
                if (results.values.all { it }) {
                    val kindToStart = pendingKind
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.BODY_SENSORS_BACKGROUND) != PackageManager.PERMISSION_GRANTED) {
                        waitingForBackgroundSensors = true
                        backgroundPermissionLauncher.launch(Manifest.permission.BODY_SENSORS_BACKGROUND)
                    } else kindToStart?.let { WorkoutRecordingService.start(this@WatchActivity, it) }
                } else {
                    WorkoutSessionUi.status = "Allow heart-rate access to track workouts"
                    pendingKind = null
                }
            }

            fun requestStart(kind: String) {
                if (WorkoutSessionUi.isActive) return
                if ((kind == "Run" || kind == "Walk") &&
                    !getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    WorkoutSessionUi.status = "Turn on location to record your route"
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    return
                }
                pendingKind = kind
                val needed = buildList {
                    add(Manifest.permission.BODY_SENSORS)
                    add(Manifest.permission.ACTIVITY_RECOGNITION)
                    if (kind == "Run" || kind == "Walk") {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                }.distinct().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
                else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.BODY_SENSORS_BACKGROUND) != PackageManager.PERMISSION_GRANTED) {
                    waitingForBackgroundSensors = true
                    backgroundPermissionLauncher.launch(Manifest.permission.BODY_SENSORS_BACKGROUND)
                } else WorkoutRecordingService.start(this, kind)
            }

            LaunchedEffect(incomingStartKind) {
                incomingStartKind?.let { requested ->
                    incomingStartKind = null
                    requestStart(requested)
                }
            }

            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFD6AE54), onPrimary = Color(0xFF101A33), secondary = Color(0xFFD6AE54), background = Color(0xFF101A33), surface = Color(0xFF1B2743), onSurface = Color.White)) {
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF101A33)).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("PRESS ON", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFFD6AE54))
                    Spacer(Modifier.height(8.dp))
                    if (!active) {
                        OutlinedButton(
                            onClick = { menuExpanded = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFD6AE54)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD6AE54)),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            Text("$selectedKind  ▾", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                        }
                        if (menuExpanded) {
                            Dialog(onDismissRequest = { menuExpanded = false }) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                    shape = MaterialTheme.shapes.extraLarge,
                                    color = Color(0xFF1B2743),
                                    contentColor = Color.White,
                                    tonalElevation = 8.dp
                                ) {
                                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                        Text(
                                            "CHOOSE WORKOUT",
                                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                            color = Color(0xFFD6AE54),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center
                                        )
                                        Text(
                                            "Tap a workout to choose it",
                                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                            color = Color.LightGray,
                                            style = MaterialTheme.typography.labelSmall,
                                            textAlign = TextAlign.Center
                                        )
                                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                                            items(workoutKinds) { option ->
                                                val selectedOption = option == selectedKind
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(if (selectedOption) Color.White.copy(alpha = 0.09f) else Color.Transparent)
                                                        .clickable {
                                                            selectedKind = option
                                                            menuExpanded = false
                                                        }
                                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    WorkoutTypeIcon(option, if (selectedOption) Color(0xFFD6AE54) else Color.White)
                                                    Text(
                                                        option,
                                                        modifier = Modifier.weight(1f),
                                                        color = if (selectedOption) Color(0xFFD6AE54) else Color.White,
                                                        fontWeight = if (selectedOption) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(status, style = MaterialTheme.typography.bodySmall, color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { requestStart(selectedKind) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD6AE54), contentColor = Color(0xFF101A33))) {
                            Text("Start workout", maxLines = 1, softWrap = false)
                        }
                    } else {
                        Text("$kind · ${if (paused) "PAUSED" else "RECORDING"}", style = MaterialTheme.typography.labelSmall, color = Color(0xFFD6AE54), fontWeight = FontWeight.Bold)
                        Text("%02d:%02d".format(elapsed / 60, elapsed % 60), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false)
                        Text("♥ ${heartRate?.let { "$it bpm" } ?: "-- bpm"}", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE57373), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Button(
                                onClick = { WorkoutRecordingService.command(this@WatchActivity, if (paused) WorkoutRecordingService.ACTION_RESUME else WorkoutRecordingService.ACTION_PAUSE) },
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD6AE54), contentColor = Color(0xFF101A33))
                            ) { Text(if (paused) "Resume" else "Pause", maxLines = 1, softWrap = false, fontSize = 11.sp) }
                            Button(
                                onClick = { WorkoutRecordingService.command(this@WatchActivity, WorkoutRecordingService.ACTION_FINISH) },
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB23A48), contentColor = Color.White)
                            ) { Text("Finish", maxLines = 1, softWrap = false, fontSize = 11.sp) }
                        }
                        Text(status, style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
                    }
                    if (waitingForBackgroundSensors) Text("Background heart-rate access is needed for long workouts", color = Color(0xFFD6AE54), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingStartKind = workoutKindFromIntent(intent)
    }

    private fun workoutKindFromIntent(intent: Intent): String? {
        val uri = intent.data ?: return null
        if (intent.action != Intent.ACTION_VIEW || uri.scheme != "presson" || uri.host != "workout" || uri.path != "/start") return null
        return uri.getQueryParameter("kind")?.takeIf { it in workoutKinds }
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

