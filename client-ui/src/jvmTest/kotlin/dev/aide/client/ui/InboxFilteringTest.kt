package dev.aide.client.ui

import dev.aide.client.ui.screens.unreviewed
import dev.aide.domain.ChangePacket
import dev.aide.domain.ChangeSource
import dev.aide.domain.FileChange
import dev.aide.domain.FileChangeKind
import dev.aide.domain.Hunk
import dev.aide.domain.HunkId
import dev.aide.domain.HunkKind
import dev.aide.domain.HunkLine
import dev.aide.domain.LineKind
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.RiskLevel
import dev.aide.domain.TaskId
import dev.aide.domain.TestState
import dev.aide.domain.TestStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.Instant

/**
 * T-1.28: правило «непроверенные пакеты» — чистая функция, единый источник для
 * инбокса и автоперехода.
 */
class InboxFilteringTest {

    @Test
    fun `unreviewed оставляет AWAITING_REVIEW и IN_PROGRESS`() {
        val awaiting = packet(id = "p1", status = PacketStatus.AWAITING_REVIEW)
        val inProgress = packet(id = "p2", status = PacketStatus.IN_PROGRESS)
        val accepted = packet(id = "p3", status = PacketStatus.ACCEPTED)
        val rejected = packet(id = "p4", status = PacketStatus.REJECTED)

        val result = unreviewed(listOf(awaiting, inProgress, accepted, rejected))

        assertEquals(listOf(awaiting, inProgress).map { it.id }, result.map { it.id })
    }

    @Test
    fun `unreviewed сортирует по createdAt по убыванию`() {
        val older = packet(id = "old", status = PacketStatus.AWAITING_REVIEW, createdAt = Instant.fromEpochSeconds(1))
        val newer = packet(id = "new", status = PacketStatus.AWAITING_REVIEW, createdAt = Instant.fromEpochSeconds(2))

        val result = unreviewed(listOf(older, newer))

        assertEquals(listOf("new", "old"), result.map { it.id.value })
    }

    @Test
    fun `при равном createdAt порядок по id`() {
        val same = Instant.fromEpochSeconds(1)
        val b = packet(id = "p-b", status = PacketStatus.AWAITING_REVIEW, createdAt = same)
        val a = packet(id = "p-a", status = PacketStatus.AWAITING_REVIEW, createdAt = same)

        val result = unreviewed(listOf(b, a))

        assertEquals(listOf("p-a", "p-b"), result.map { it.id.value })
    }

    private fun packet(
        id: String,
        status: PacketStatus,
        createdAt: Instant = Instant.fromEpochSeconds(1),
    ): ChangePacket = ChangePacket(
        id = PacketId(id),
        taskId = TaskId("task-$id"),
        revision = 1,
        title = "",
        summary = "",
        files = listOf(
            FileChange(
                path = "src/$id.kt",
                changeKind = FileChangeKind.MODIFIED,
                hunks = listOf(
                    Hunk(
                        id = HunkId("h-$id"),
                        filePath = "src/$id.kt",
                        startLine = 1,
                        kind = HunkKind.REPLACE,
                        risk = RiskLevel.NORMAL,
                        lines = listOf(
                            HunkLine(kind = LineKind.CONTEXT, oldNumber = 1, newNumber = 1, text = "x"),
                        ),
                    ),
                ),
                addedLines = 0,
                removedLines = 0,
            ),
        ),
        risk = RiskLevel.NORMAL,
        tests = TestStatus(state = TestState.NOT_RUN),
        source = ChangeSource.AGENT,
        status = status,
        branch = "ai/task-$id",
        createdAt = createdAt,
    )
}
