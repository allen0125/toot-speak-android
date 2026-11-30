package com.allen0125.tootspeak.ui.vocab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.model.VocabularyItem
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.EmptyState
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType

@Composable
fun VocabularyScreen(onSettings: () -> Unit) {
    val container = LocalAppContainer.current
    val state by container.activity.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("词本") },
                    actions = { IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "设置") } },
                )
                SecondaryTabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("收藏 ${state.vocabulary.size}") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("听写盲区") })
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (tab == 0) SavedList(state.vocabulary) else BlindSpots()
        }
    }
}

@Composable
private fun SavedList(items: List<VocabularyItem>) {
    val container = LocalAppContainer.current
    val study = LocalStudyColors.current
    if (items.isEmpty()) {
        EmptyState(Icons.Outlined.BookmarkBorder, "还没有收藏", "在精析阶段轻触单词或词搭，即可连同原句收入词本。")
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items, key = { it.id }) { item ->
            val dismiss = rememberSwipeToDismissBoxState()
            LaunchedEffect(dismiss.currentValue) {
                if (dismiss.currentValue != SwipeToDismissBoxValue.Settled) container.activity.removeVocabulary(item)
            }
            SwipeToDismissBox(
                state = dismiss,
                backgroundContent = {
                    Box(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer, CardDefaults.shape).padding(horizontal = 24.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) { Icon(Icons.Outlined.Delete, contentDescription = "移除", tint = MaterialTheme.colorScheme.onErrorContainer) }
                },
                enableDismissFromStartToEnd = false,
            ) {
                Card(onClick = { container.activity.bumpVocabularyMastery(item) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(item.term, style = StudyType.title.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize))
                            Spacer(Modifier.width(8.dp))
                            Text(item.phonetic, style = StudyType.counter, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
                            // Mastery 0…3, bumped by tapping the card
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                repeat(3) { i ->
                                    Box(Modifier.size(6.dp).background(if (i < item.masteryScore) study.mastery else MaterialTheme.colorScheme.outlineVariant, CircleShape))
                                }
                            }
                            IconButton(onClick = { container.speaker.speak(item.term) }) {
                                Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = "发音")
                            }
                        }
                        Text("${item.pos}  ${item.meaning}", style = MaterialTheme.typography.bodyMedium)
                        Text("“${item.contextSentence}”", style = StudyType.passageQuiet.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            listOfNotNull(item.collectionName, item.lessonTitle).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
        }
        item { Text("轻触卡片标记掌握程度 · 向左滑动移除", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
    }
}

/** Words missed in dictation across all lessons, most frequent first. */
@Composable
private fun BlindSpots() {
    val container = LocalAppContainer.current
    val state by container.activity.state.collectAsStateWithLifecycle()
    val counts = state.progressByLesson.values.flatMap { it.missedWords }.groupingBy { it }.eachCount()
        .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    if (counts.isEmpty()) {
        EmptyState(Icons.Outlined.Hearing, "暂无听写盲区", "逐句听写中漏听的弱读虚词与连读盲区会自动归纳在这里。")
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(counts, key = { it.key }) { (word, count) ->
            val lookup = container.library.lookup(word)
            OutlinedCard(onClick = { container.speaker.speak(word) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(word, style = StudyType.title)
                        lookup?.senses?.firstOrNull()?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                    Text("×$count", style = StudyType.counter, color = LocalStudyColors.current.missedWeakForm)
                }
            }
        }
    }
}
