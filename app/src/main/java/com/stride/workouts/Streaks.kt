package com.stride.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.Year
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.time.format.TextStyle
import java.util.Locale

private val AccentGreen = Color(0xFFD6AE54)

data class StreakSummary(
    val currentDays: Int,
    val longestDays: Int,
    val currentWeeks: Int,
    val longestWeeks: Int,
    val workoutDates: Set<LocalDate>
) {
    companion object {
        fun from(workouts: List<Workout>, today: LocalDate = LocalDate.now()): StreakSummary {
            val zone = ZoneId.systemDefault()
            val dates = workouts.map { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.toSortedSet()

            var longest = 0
            var run = 0
            var previous: LocalDate? = null
            dates.forEach { date ->
                run = if (previous?.plusDays(1) == date) run + 1 else 1
                if (run > longest) longest = run
                previous = date
            }

            var current = 0
            var day = when {
                today in dates -> today
                today.minusDays(1) in dates -> today.minusDays(1)
                else -> null
            }
            while (day != null && day in dates) {
                current++
                day = day.minusDays(1)
            }

            val workoutWeeks = dates.map { it.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)) }.toSortedSet()
            var longestWeeks = 0
            var consecutiveWeeks = 0
            var previousWeek: LocalDate? = null
            workoutWeeks.forEach { week ->
                consecutiveWeeks = if (previousWeek?.plusWeeks(1) == week) consecutiveWeeks + 1 else 1
                longestWeeks = maxOf(longestWeeks, consecutiveWeeks)
                previousWeek = week
            }

            val currentWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
            var week = if (currentWeek in workoutWeeks) currentWeek else currentWeek.minusWeeks(1)
            var currentWeeks = 0
            while (week in workoutWeeks) {
                currentWeeks++
                week = week.minusWeeks(1)
            }
            return StreakSummary(current, longest, currentWeeks, longestWeeks, dates)
        }
    }
}

data class Achievement(
    val title: String,
    val description: String,
    val progress: Double,
    val target: Double,
    val unit: String,
    val category: String = "Milestones"
) {
    val unlocked: Boolean get() = progress >= target
}

fun achievementsFor(workouts: List<Workout>, streak: StreakSummary): List<Achievement> {
    val totalWorkouts = workouts.size.toDouble()
    val totalHours = workouts.sumOf { it.durationSeconds } / 3600.0
    val totalCalories = workouts.sumOf { it.calories ?: 0 }.toDouble()
    val maxWorkoutMinutes = (workouts.maxOfOrNull { it.durationSeconds } ?: 0L) / 60.0
    val uniqueKindsCount = workouts.map { it.kind.split("·").first().trim() }.distinct().size.toDouble()
    val heartRateWorkouts = workouts.count { it.heartRateSamples.isNotEmpty() || it.averageHeartRate != null }.toDouble()
    val highIntensityWorkouts = workouts.count { (it.averageHeartRate ?: 0) >= 140 }.toDouble()
    val localWorkouts = workouts.map { it to Instant.ofEpochMilli(it.startedAt).atZone(ZoneId.systemDefault()) }
    val localDates = localWorkouts.map { it.second.toLocalDate() }.distinct()
    val monthWorkoutCounts = localWorkouts.groupBy { YearMonth.from(it.second) }
    val monthActiveDayCounts = localDates.groupBy { YearMonth.from(it) }.mapValues { it.value.distinct().size }
    val sundayWeekCounts = localWorkouts.groupBy { it.second.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)) }
    val weekendWorkouts = localWorkouts.count { it.second.dayOfWeek == DayOfWeek.SATURDAY || it.second.dayOfWeek == DayOfWeek.SUNDAY }.toDouble()
    val earlyWorkouts = localWorkouts.count { it.second.hour < 7 }.toDouble()
    val lateWorkouts = localWorkouts.count { it.second.hour >= 20 }.toDouble()
    val weekdaysWorked = localDates.map { it.dayOfWeek }.distinct().size.toDouble()
    val twoWorkoutDays = localWorkouts.groupBy { it.second.toLocalDate() }.count { it.value.size >= 2 }.toDouble()
    val long45Workouts = workouts.count { it.durationSeconds >= 45 * 60 }.toDouble()
    val long90Workouts = workouts.count { it.durationSeconds >= 90 * 60 }.toDouble()
    val bestCalendarYear = localWorkouts.groupBy { Year.from(it.second) }.values.maxOfOrNull { it.size }?.toDouble() ?: 0.0
    fun matchingKind(kind: String) = workouts.filter { it.kind.trim().substringBefore(" ").equals(kind, ignoreCase = true) }
    val rides = matchingKind("Ride")
    val strength = matchingKind("Strength")
    val runs = matchingKind("Run")
    val walks = matchingKind("Walk")
    val cardio = matchingKind("Cardio")
    fun hours(items: List<Workout>) = items.sumOf { it.durationSeconds } / 3600.0
    val rideHours = hours(rides)
    val strengthHours = hours(strength)
    val runHours = hours(runs)
    val walkHours = hours(walks)
    val cardioHours = hours(cardio)

    val original = listOf(
        // Workout Volume
        Achievement("First Steps", "Start your Press On journey.", totalWorkouts, 1.0, "workouts"),
        Achievement("Getting Serious", "Complete 5 workouts.", totalWorkouts, 5.0, "workouts"),
        Achievement("Finding Your Rhythm", "Complete 10 workouts.", totalWorkouts, 10.0, "workouts"),
        Achievement("Quarter Century", "Complete 25 workouts.", totalWorkouts, 25.0, "workouts"),
        Achievement("Committed", "Complete 50 workouts.", totalWorkouts, 50.0, "workouts"),
        Achievement("Century Club", "Complete 100 workouts.", totalWorkouts, 100.0, "workouts"),
        Achievement("Bicentennial", "Complete 200 workouts.", totalWorkouts, 200.0, "workouts"),
        Achievement("Legend Status", "Complete 500 workouts.", totalWorkouts, 500.0, "workouts"),

        // Duration & Hours
        Achievement("Quick Start", "Log your first hour of activity.", totalHours, 1.0, "hours"),
        Achievement("Five Hours", "Spend 5 hours working out.", totalHours, 5.0, "hours"),
        Achievement("Ten Hours", "Build up 10 workout hours.", totalHours, 10.0, "hours"),
        Achievement("Twenty-Five Hours", "Accumulate 25 total workout hours.", totalHours, 25.0, "hours"),
        Achievement("Half-Centurion", "Log 50 workout hours.", totalHours, 50.0, "hours"),
        Achievement("Endurance Master", "Log 100 total workout hours.", totalHours, 100.0, "hours"),

        // Streaks
        Achievement("Hat Trick", "Work out 3 consecutive days.", streak.longestDays.toDouble(), 3.0, "days"),
        Achievement("One Week Streak", "Work out 7 consecutive days.", streak.longestDays.toDouble(), 7.0, "days"),
        Achievement("Two Weeks Strong", "Maintain a 14-day workout streak.", streak.longestDays.toDouble(), 14.0, "days"),
        Achievement("One Month Streak", "Work out on 30 consecutive days.", streak.longestDays.toDouble(), 30.0, "days"),
        Achievement("Unstoppable", "Build a massive 60-day streak.", streak.longestDays.toDouble(), 60.0, "days"),

        // Intensity & Heart Rate
        Achievement("Heart Rate Tracker", "Record heart rate in 5 workouts.", heartRateWorkouts, 5.0, "workouts"),
        Achievement("Cardio Warrior", "Complete 5 workouts with avg HR ≥ 140 bpm.", highIntensityWorkouts, 5.0, "workouts"),
        Achievement("Calorie Crusher", "Log a total of 1,000 calories.", totalCalories, 1000.0, "cal"),
        Achievement("Calorie Inferno", "Log a total of 5,000 calories.", totalCalories, 5000.0, "cal"),

        // Variety & Single Session Milestones
        Achievement("Long Hauler", "Complete a workout lasting at least 45 minutes.", maxWorkoutMinutes, 45.0, "min"),
        Achievement("Marathoner", "Complete a workout lasting at least 60 minutes.", maxWorkoutMinutes, 60.0, "min"),
        Achievement("Multitasker", "Try 3 different workout disciplines.", uniqueKindsCount, 3.0, "types"),
    )

    val additional = listOf(
        Achievement("Weekend Regular", "Complete 10 weekend workouts.", weekendWorkouts, 10.0, "workouts"),
        Achievement("Weekend Warrior", "Complete 50 weekend workouts.", weekendWorkouts, 50.0, "workouts"),
        Achievement("Daybreak Club", "Start 10 workouts before 7 a.m.", earlyWorkouts, 10.0, "workouts"),
        Achievement("Dawn Patrol", "Start 50 workouts before 7 a.m.", earlyWorkouts, 50.0, "workouts"),
        Achievement("After Hours", "Complete 10 workouts at or after 8 p.m.", lateWorkouts, 10.0, "workouts"),
        Achievement("Midnight Oil", "Complete 50 workouts at or after 8 p.m.", lateWorkouts, 50.0, "workouts"),
        Achievement("Seven-Day Sampler", "Work out on every day of the week.", weekdaysWorked, 7.0, "days"),
        Achievement("Busy Week", "Complete 5 workouts in one calendar week.", sundayWeekCounts.values.maxOfOrNull { it.size }?.toDouble() ?: 0.0, 5.0, "workouts/week"),
        Achievement("Full Calendar", "Complete 10 workouts in one calendar month.", monthWorkoutCounts.values.maxOfOrNull { it.size }?.toDouble() ?: 0.0, 10.0, "workouts/month"),
        Achievement("Monthly Momentum", "Work out on 10 different days in one month.", monthActiveDayCounts.values.maxOrNull()?.toDouble() ?: 0.0, 10.0, "days/month"),
        Achievement("Month in Motion", "Work out on 20 different days in one month.", monthActiveDayCounts.values.maxOrNull()?.toDouble() ?: 0.0, 20.0, "days/month"),
        Achievement("Double Session", "Complete two workouts in one day.", twoWorkoutDays, 1.0, "days"),
        Achievement("Double-Digit Days", "Complete two workouts on 10 different days.", twoWorkoutDays, 10.0, "days"),
        Achievement("Quarter Year", "Work out on 90 different days.", localDates.size.toDouble(), 90.0, "days"),
        Achievement("Year of Effort", "Work out on 365 different days.", localDates.size.toDouble(), 365.0, "days"),
        Achievement("Long Session", "Complete 5 workouts of 45 minutes or longer.", long45Workouts, 5.0, "workouts"),
        Achievement("Endurance Series", "Complete 25 workouts of 45 minutes or longer.", long45Workouts, 25.0, "workouts"),
        Achievement("Ninety-Minute Club", "Complete 5 workouts of 90 minutes or longer.", long90Workouts, 5.0, "workouts"),
        Achievement("Heart on Record", "Record heart rate in 25 workouts.", heartRateWorkouts, 25.0, "workouts"),
        Achievement("All-Rounder", "Try at least 5 different workout types.", uniqueKindsCount, 5.0, "types"),
        Achievement("Year's Work", "Complete 25 workouts in one calendar year.", bestCalendarYear, 25.0, "workouts"),
        Achievement("Year-Round Effort", "Complete 100 workouts in one calendar year.", bestCalendarYear, 100.0, "workouts"),
        Achievement("Two Hundred Hours", "Accumulate 200 workout hours.", totalHours, 200.0, "hours"),
        Achievement("Five Hundred Hours", "Accumulate 500 workout hours.", totalHours, 500.0, "hours"),
        Achievement("Ten Thousand Calories", "Log 10,000 calories across your workouts.", totalCalories, 10000.0, "cal"),
        Achievement("Fuel Tank", "Log 25,000 calories across your workouts.", totalCalories, 25000.0, "cal"),

        // Ride milestones
        Achievement("Ride: First Spin", "Complete your first ride.", rides.size.toDouble(), 1.0, "workouts"),
        Achievement("Ride: Ten Rides", "Complete 10 rides.", rides.size.toDouble(), 10.0, "workouts"),
        Achievement("Ride: Ride Regular", "Complete 25 rides.", rides.size.toDouble(), 25.0, "workouts"),
        Achievement("Ride: Half Century", "Complete 50 rides.", rides.size.toDouble(), 50.0, "workouts"),
        Achievement("Ride: Century", "Complete 100 rides.", rides.size.toDouble(), 100.0, "workouts"),
        Achievement("Ride: Five Hours", "Spend 5 hours riding.", rideHours, 5.0, "hours"),
        Achievement("Ride: Twenty Hours", "Spend 20 hours riding.", rideHours, 20.0, "hours"),
        Achievement("Ride: Fifty Hours", "Spend 50 hours riding.", rideHours, 50.0, "hours"),

        // Strength milestones
        Achievement("Strength: First Session", "Complete your first strength workout.", strength.size.toDouble(), 1.0, "workouts"),
        Achievement("Strength: Ten Sessions", "Complete 10 strength workouts.", strength.size.toDouble(), 10.0, "workouts"),
        Achievement("Strength: Twenty-Five", "Complete 25 strength workouts.", strength.size.toDouble(), 25.0, "workouts"),
        Achievement("Strength: Fifty Sessions", "Complete 50 strength workouts.", strength.size.toDouble(), 50.0, "workouts"),
        Achievement("Strength: Five Hours", "Spend 5 hours strength training.", strengthHours, 5.0, "hours"),
        Achievement("Strength: Twenty Hours", "Spend 20 hours strength training.", strengthHours, 20.0, "hours"),
        Achievement("Strength: Fifty Hours", "Spend 50 hours strength training.", strengthHours, 50.0, "hours"),

        // Run milestones
        Achievement("Run: First Run", "Complete your first run.", runs.size.toDouble(), 1.0, "workouts"),
        Achievement("Run: Ten Runs", "Complete 10 runs.", runs.size.toDouble(), 10.0, "workouts"),
        Achievement("Run: Twenty-Five", "Complete 25 runs.", runs.size.toDouble(), 25.0, "workouts"),
        Achievement("Run: Fifty Runs", "Complete 50 runs.", runs.size.toDouble(), 50.0, "workouts"),
        Achievement("Run: Five Hours", "Spend 5 hours running.", runHours, 5.0, "hours"),
        Achievement("Run: Twenty Hours", "Spend 20 hours running.", runHours, 20.0, "hours"),

        // Walk milestones
        Achievement("Walk: First Walk", "Complete your first walk.", walks.size.toDouble(), 1.0, "workouts"),
        Achievement("Walk: Twenty-Five Walks", "Complete 25 walks.", walks.size.toDouble(), 25.0, "workouts"),
        Achievement("Walk: Fifty Walks", "Complete 50 walks.", walks.size.toDouble(), 50.0, "workouts"),
        Achievement("Walk: Century", "Complete 100 walks.", walks.size.toDouble(), 100.0, "workouts"),
        Achievement("Walk: Ten Hours", "Spend 10 hours walking.", walkHours, 10.0, "hours"),
        Achievement("Walk: Fifty Hours", "Spend 50 hours walking.", walkHours, 50.0, "hours"),

        // Cardio milestones
        Achievement("Cardio: First Class", "Complete your first cardio workout.", cardio.size.toDouble(), 1.0, "workouts"),
        Achievement("Cardio: Ten Sessions", "Complete 10 cardio workouts.", cardio.size.toDouble(), 10.0, "workouts"),
        Achievement("Cardio: Twenty-Five", "Complete 25 cardio workouts.", cardio.size.toDouble(), 25.0, "workouts"),
        Achievement("Cardio: Fifty Sessions", "Complete 50 cardio workouts.", cardio.size.toDouble(), 50.0, "workouts"),
        Achievement("Cardio: Ten Hours", "Spend 10 hours doing cardio.", cardioHours, 10.0, "hours"),
        Achievement("Cardio: Twenty-Five Hours", "Spend 25 hours doing cardio.", cardioHours, 25.0, "hours")
    )
    val categories = listOf("Workout Volume", "Duration & Hours", "Streaks", "Intensity & Heart Rate", "Variety & Sessions")
    val categorizedOriginal = original.mapIndexed { index, achievement ->
        val category = if (achievement.title.contains("Calorie")) {
            "Calories Logged"
        } else when (index) {
            in 0..7 -> categories[0]
            in 8..13 -> categories[1]
            in 14..18 -> categories[2]
            in 19..22 -> categories[3]
            else -> categories[4]
        }
        achievement.copy(category = category)
    }
    val showUpTitles = setOf("Weekend Regular", "Weekend Warrior", "Daybreak Club", "Dawn Patrol", "After Hours", "Midnight Oil", "Seven-Day Sampler", "Busy Week", "Full Calendar", "Monthly Momentum", "Month in Motion", "Double Session", "Double-Digit Days")
    return categorizedOriginal + additional.map { achievement ->
        val category = when {
            achievement.title in showUpTitles -> "Show Up Your Way"
            achievement.title.startsWith("Ride:") -> "Ride Milestones"
            achievement.title.startsWith("Strength:") -> "Strength Milestones"
            achievement.title.startsWith("Run:") -> "Running Milestones"
            achievement.title.startsWith("Walk:") -> "Walking Milestones"
            achievement.title.startsWith("Cardio:") -> "Cardio Milestones"
            achievement.title.contains("Calorie") || achievement.title == "Fuel Tank" -> "Calories Logged"
            achievement.title.contains("Heart") -> "Intensity & Heart Rate"
            achievement.title == "All-Rounder" -> "Variety & Sessions"
            achievement.title.contains("Session") || achievement.title.contains("Endurance") || achievement.title.contains("Ninety") || achievement.title.contains("Hour") -> "Duration & Hours"
            else -> "Workout Volume"
        }
        achievement.copy(category = category)
    }
}

@Composable
fun StreakCard(summary: StreakSummary, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("CURRENT STREAK", color = Color.Gray, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text("${summary.currentDays} ${if (summary.currentDays == 1) "day" else "days"}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("${summary.currentWeeks} ${if (summary.currentWeeks == 1) "week" else "weeks"}", color = AccentGreen, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("BEST STREAK", color = Color.Gray, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text("${summary.longestDays} days", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("${summary.longestWeeks} ${if (summary.longestWeeks == 1) "week" else "weeks"}", color = AccentGreen, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        WeekActivityRow(summary.workoutDates)
    }
}

@Composable
private fun WeekActivityRow(workoutDates: Set<LocalDate>) {
    val today = LocalDate.now()
    val sundayOffset = today.dayOfWeek.value.toLong() % 7L
    val sunday = today.minusDays(sundayOffset)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        (0..6).forEach { offset ->
            val day = sunday.plusDays(offset.toLong())
            val completed = day in workoutDates
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.US), color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                Box(
                    Modifier.size(28.dp).background(if (completed) AccentGreen else Color(0xFFE8EBE9), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (completed) "✓" else "${day.dayOfMonth}", color = if (completed) Color.White else Color.Gray, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
fun AchievementsScreen(workouts: List<Workout>, modifier: Modifier = Modifier) {
    val streak = StreakSummary.from(workouts)
    val achievements = achievementsFor(workouts, streak)
    val earnedCount = achievements.count { it.unlocked }
    Column(modifier.fillMaxSize().padding(horizontal = 22.dp).padding(top = 32.dp, bottom = 20.dp)) {
        Text("ACHIEVEMENTS", style = MaterialTheme.typography.labelLarge, color = AccentGreen, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("Keep pressing on.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        StreakCard(streak)
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("MILESTONES", style = MaterialTheme.typography.labelLarge, color = Color.Gray, fontWeight = FontWeight.Bold)
            Text("$earnedCount / ${achievements.size} earned", style = MaterialTheme.typography.labelMedium, color = AccentGreen)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            achievements.map { it.category }.distinct().forEach { category ->
                Text(category.uppercase(Locale.US), style = MaterialTheme.typography.labelLarge, color = Color.Gray, fontWeight = FontWeight.Bold)
                if (category == "Calories Logged") {
                    Text("Live workout calories are estimated by your watch when supported. Estimates include basal and activity calories; manual workouts can use calories you enter.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
                achievements.filter { it.category == category }.forEach { AchievementCard(it) }
            }
        }
    }
}

@Composable
private fun AchievementCard(achievement: Achievement) {
    val displayedProgress = achievement.progress.coerceAtMost(achievement.target)
    val progressLabel = when (achievement.unit) {
        "hours" -> "%.1f / %.0f hours".format(Locale.US, displayedProgress, achievement.target)
        "cal" -> "%.0f / %.0f cal".format(Locale.US, displayedProgress, achievement.target)
        "min" -> "${displayedProgress.toInt()} / ${achievement.target.toInt()} min"
        else -> "${displayedProgress.toInt()} / ${achievement.target.toInt()} ${achievement.unit}"
    }
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(if (achievement.unlocked) Color(0xFFFFE7B7) else Color(0xFFECEFED), CircleShape), contentAlignment = Alignment.Center) {
                Text(if (achievement.unlocked) "★" else "○", color = if (achievement.unlocked) Color(0xFFB87800) else Color.Gray)
            }
            Column(Modifier.weight(1f)) {
                Text(achievement.title, fontWeight = FontWeight.SemiBold)
                Text(achievement.description, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            if (achievement.unlocked) Text("EARNED", color = AccentGreen, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
        if (!achievement.unlocked) {
            LinearProgressIndicator(
                progress = { (achievement.progress / achievement.target).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = AccentGreen,
                trackColor = Color(0xFFECEFED)
            )
            Text(progressLabel, color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
    }
}
