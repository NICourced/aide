package dev.aide.client.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.aide.domain.ChangePacket
import dev.aide.domain.FileChange
import dev.aide.domain.HunkLine
import dev.aide.domain.LineKind
import dev.aide.client.ui.strings.Strings

/**
 * Временный экран просмотра diff пакета (T-1.28).
 *
 * Показывает файлы пакета списком и строки hunk'ов: добавленные зелёным,
 * удалённые красным, контекст приглушён. Текст строк — без diff-префиксов
 * (FR-DIFF-5). Навигация по hunk'ам, жесты, мини-карта, word-level diff и
 * режим «до/после» — в T-1.33+.
 */
@Composable
fun PacketDiffScreen(
    packet: ChangePacket,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(packet.title, style = MaterialTheme.typography.titleLarge)
        Button(onClick = onBack, modifier = Modifier.testTag("packet-diff-back")) {
            Text(Strings.text(Strings.actionBack))
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("packet-diff"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(packet.files, key = { it.path }) { file ->
                FileDiffCard(file = file)
            }
        }
    }
}

/** Карточка файла: имя и строки hunk'ов. */
@Composable
private fun FileDiffCard(file: FileChange, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("packet-diff-file-${file.path}")
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(file.path, style = MaterialTheme.typography.titleMedium)
        file.hunks.forEach { hunk ->
            hunk.lines.forEach { line ->
                DiffLine(line = line)
            }
        }
    }
}

/** Одна строка diff: цвет по роли, текст без префикса. */
@Composable
private fun DiffLine(line: HunkLine) {
    val color = when (line.kind) {
        LineKind.ADDED -> MaterialTheme.colorScheme.primary
        LineKind.REMOVED -> MaterialTheme.colorScheme.error
        LineKind.CONTEXT -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = line.text,
        color = color,
        style = MaterialTheme.typography.bodySmall,
    )
}
