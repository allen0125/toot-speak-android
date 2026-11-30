package com.allen0125.tootspeak.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.data.ActivityState
import com.allen0125.tootspeak.model.LearningStage
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

@Composable
fun ActivityScreen(onSettings: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.activity.state.collectAsStateWithLifecycle()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val study = LocalStudyColors.current

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("学习足迹") },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "设置") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                val today = state.todayLog
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(96.dp)) {
                            CircularProgressIndicator(
                                progress = { state.todayProgressRatio(settings.dailyGoalMinutes).toFloat() },
                                modifier = Modifier.size(96.dp),
                                color = study.mastery,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                strokeWidth = 8.dp,
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${today.totalMinutes}", style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace))
                                Text("/ ${settings.dailyGoalMinutes} min", style = StudyType.counter, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.width(20.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("今日专注时长", style = MaterialTheme.typography.titleMedium)
                            Text("听写 ${today.sentencesDictated} 句 · 背诵 ${today.recitationCount} 次 · 转述 ${today.retellingCount} 次", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stat("连续", "${state.currentStreakDays}", "天", Modifier.weight(1f))
                    Stat("最长", "${state.longestStreakDays}", "天", Modifier.weight(1f))
                    Stat("通关", "${state.masteredLessonsCount}", "课", Modifier.weight(1f))
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stat("累计", "${state.totalStudyMinutes}", "分钟", Modifier.weight(1f))
                    Stat("累计听写", "${state.totalSentencesDictated}", "句", Modifier.weight(1f))
                }
            }
            item { Heatmap(state) }
            item { StageDistribution(state) }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String, modifier: Modifier) {
    OutlinedCard(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium))
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("M 月 d 日")

/** 16 weeks × 7 days, newest column on the right; tap a day for its numbers. */
@Composable
private fun Heatmap(state: ActivityState) {
    val study = LocalStudyColors.current
    val today = LocalDate.now()
    val lastMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val start = lastMonday.minusWeeks(15)
    var selected by remember { mutableStateOf<LocalDate?>(null) }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("近 16 周", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                for (week in 0 until 16) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (day in 0 until 7) {
                            val date = start.plusWeeks(week.toLong()).plusDays(day.toLong())
                            val future = date.isAfter(today)
                            val level = if (future) 0 else state.log(date).intensityLevel
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1f)
                                    .background(if (future) MaterialTheme.colorScheme.surface else study.heat[level], RoundedCornerShape(3.dp))
                                    .then(if (date == selected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(3.dp)) else Modifier)
                                    .clickable(enabled = !future) { selected = date },
                            )
                        }
                    }
                }
            }
            val day = selected
            if (day != null) {
                val log = state.log(day)
                Text(
                    if (log.intensityLevel == 0) "${day.format(dayFormat)} · 无学习记录"
                    else "${day.format(dayFormat)} · ${log.totalMinutes} 分钟 · 听写 ${log.sentencesDictated} 句 · 背诵 ${log.recitationCount} 次",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("少", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    study.heat.forEach { Box(Modifier.size(10.dp).background(it, RoundedCornerShape(2.dp))) }
                    Text("多", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun StageDistribution(state: ActivityState) {
    val minutes = LearningStage.entries.associateWith { state.stageTotalMinutes(it) }
    val max = (minutes.values.maxOrNull() ?: 0).coerceAtLeast(1)
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("五阶投入分布", style = MaterialTheme.typography.titleSmall)
            LearningStage.entries.forEach { stage ->
                val m = minutes.getValue(stage)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stage.tabLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(44.dp))
                    LinearProgressIndicator(
                        progress = { m / max.toFloat() },
                        modifier = Modifier.weight(1f).height(8.dp),
                        color = LocalStudyColors.current.mastery,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        drawStopIndicator = {},
                    )
                    Text("${m}m", style = StudyType.counter.copy(fontSize = 12.sp), modifier = Modifier.width(52.dp).padding(start = 8.dp))
                }
            }
        }
    }
}
