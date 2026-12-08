package dev.aide.client.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.aide.domain.ChangePacket
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.client.ui.strings.Strings
import dev.aide.client.ui.strings.packetStatusResource

/**
 * Экран инбокса (T-1.28): непроверенные пакеты, тап открывает diff.
 *
 * Экран stateless: данные приходят снаружи, а фильтрация и порядок — в чистой
 * функции [unreviewed], единственном источнике правила. Состав карточки
 * (файлы, +/-, риск, тесты, источник, действия) — T-1.29, здесь только название
 * и статус.
 */
@Composable
fun InboxScreen(
    packets: List<ChangePacket>,
    onOpenPacket: (PacketId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unreviewedPackets = unreviewed(packets)
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(Strings.text(Strings.inboxTitle), style = MaterialTheme.typography.titleLarge)
        if (unreviewedPackets.isEmpty()) {
            Text(
                Strings.text(Strings.inboxEmpty),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("inbox-empty"),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("inbox-list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(unreviewedPackets, key = { it.id.value }) { packet ->
                    PacketCard(packet = packet, onClick = { onOpenPacket(packet.id) })
                }
            }
        }
    }
}

/** Карточка пакета: название и текстовый статус. */
@Composable
private fun PacketCard(
    packet: ChangePacket,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("packet-card-${packet.id.value}")
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(packet.title, style = MaterialTheme.typography.titleMedium)
            Text(
                Strings.text(packetStatusResource(packet.status)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Возвращает непроверенные пакеты в порядке от новых к старым.
 *
 * Решённые пакеты ([ACCEPTED]/[REJECTED]) отбрасываются. Порядок — по
 * [createdAt] по убыванию, при равенстве — по [ChangePacket.id].
 */
internal fun unreviewed(packets: List<ChangePacket>): List<ChangePacket> = packets
    .filter { it.status == PacketStatus.AWAITING_REVIEW || it.status == PacketStatus.IN_PROGRESS }
    .sortedWith(compareByDescending<ChangePacket> { it.createdAt }.thenBy { it.id.value })
