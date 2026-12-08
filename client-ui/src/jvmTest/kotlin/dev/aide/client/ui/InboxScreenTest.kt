package dev.aide.client.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import dev.aide.client.ui.screens.InboxScreen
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
 * T-1.28: инбокс показывает непроверенные пакеты, фильтрует решённые и зовёт
 * колбэк при выборе карточки.
 */
@OptIn(ExperimentalTestApi::class)
class InboxScreenTest {

    @Test
    fun `два непроверенных пакета — две карточки с их названиями`() = runComposeUiTest {
        val first = packet(id = "p1", title = "Первый пакет", status = PacketStatus.AWAITING_REVIEW)
        val second = packet(id = "p2", title = "Второй пакет", status = PacketStatus.IN_PROGRESS)

        setContent { InboxScreen(packets = listOf(first, second), onOpenPacket = {}) }

        onNodeWithTag("inbox-list").assertIsDisplayed()
        onNodeWithTag("packet-card-p1").assertIsDisplayed()
        onNodeWithTag("packet-card-p2").assertIsDisplayed()
        onNodeWithText("Первый пакет").assertIsDisplayed()
        onNodeWithText("Второй пакет").assertIsDisplayed()
    }

    @Test
    fun `тап по карточке зовёт onOpenPacket с id именно этого пакета`() = runComposeUiTest {
        val first = packet(id = "p1", title = "Первый", status = PacketStatus.AWAITING_REVIEW)
        val second = packet(id = "p2", title = "Второй", status = PacketStatus.IN_PROGRESS)
        var opened: PacketId? = null

        setContent {
            InboxScreen(
                packets = listOf(first, second),
                onOpenPacket = { opened = it },
            )
        }

        onNodeWithTag("packet-card-p2").performClick()

        assertEquals(PacketId("p2"), opened, "тап должен передать id выбранного пакета")
    }

    @Test
    fun `пустой инбокс показывает текст пустого состояния`() = runComposeUiTest {
        setContent { InboxScreen(packets = emptyList(), onOpenPacket = {}) }

        onNodeWithTag("inbox-empty").assertIsDisplayed()
        onNodeWithText("Нет пакетов, ожидающих ревью").assertIsDisplayed()
    }

    @Test
    fun `принятый пакет не показывается`() = runComposeUiTest {
        val accepted = packet(id = "p-accepted", title = "Принятый", status = PacketStatus.ACCEPTED)
        val rejected = packet(id = "p-rejected", title = "Отклонённый", status = PacketStatus.REJECTED)
        val awaiting = packet(id = "p-awaiting", title = "Ожидает", status = PacketStatus.AWAITING_REVIEW)

        setContent { InboxScreen(packets = listOf(accepted, rejected, awaiting), onOpenPacket = {}) }

        onNodeWithTag("packet-card-p-awaiting").assertIsDisplayed()
        onNodeWithTag("packet-card-p-accepted").assertDoesNotExist()
        onNodeWithTag("packet-card-p-rejected").assertDoesNotExist()
    }

    @Test
    fun `у карточки виден текст статуса`() = runComposeUiTest {
        val awaiting = packet(id = "p1", title = "Пакет", status = PacketStatus.AWAITING_REVIEW)

        setContent { InboxScreen(packets = listOf(awaiting), onOpenPacket = {}) }

        onNodeWithTag("packet-card-p1").assertIsDisplayed()
        onNodeWithText("ожидает ревью").assertIsDisplayed()
    }

    private fun packet(
        id: String,
        title: String,
        status: PacketStatus,
        createdAt: Instant = Instant.fromEpochSeconds(1),
    ): ChangePacket = ChangePacket(
        id = PacketId(id),
        taskId = TaskId("task-$id"),
        revision = 1,
        title = title,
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
                            HunkLine(kind = LineKind.CONTEXT, oldNumber = 1, newNumber = 1, text = "context"),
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
