package dev.aide.client.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.aide.client.ui.screens.PacketDiffDestination
import dev.aide.client.ui.screens.PacketDiffScreen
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
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Instant

/**
 * T-1.28: временный экран diff пакета показывает файлы и строки hunk'ов без
 * diff-префиксов.
 */
@OptIn(ExperimentalTestApi::class)
class PacketDiffScreenTest {

    @Test
    fun `видны имена файлов пакета и строки hunk'ов`() = runComposeUiTest {
        val packet = samplePacket()

        setContent { PacketDiffScreen(packet = packet, onBack = {}) }

        onNodeWithTag("packet-diff").assertIsDisplayed()
        onNodeWithTag("packet-diff-file-src/Login.kt").assertIsDisplayed()
        onNodeWithText("src/Login.kt").assertIsDisplayed()
        onNodeWithText("context line").assertIsDisplayed()
    }

    @Test
    fun `добавленная строка показана`() = runComposeUiTest {
        val packet = samplePacket()

        setContent { PacketDiffScreen(packet = packet, onBack = {}) }

        onNodeWithText("added line").assertIsDisplayed()
    }

    @Test
    fun `удалённая строка показана`() = runComposeUiTest {
        val packet = samplePacket()

        setContent { PacketDiffScreen(packet = packet, onBack = {}) }

        onNodeWithText("removed line").assertIsDisplayed()
    }

    @Test
    fun `нет строк с diff-префиксами как содержимого`() = runComposeUiTest {
        val packet = samplePacket()

        setContent { PacketDiffScreen(packet = packet, onBack = {}) }

        onNodeWithText("+added line").assertDoesNotExist()
        onNodeWithText("-removed line").assertDoesNotExist()
        onNodeWithText("@@ -1,3 +1,3 @@").assertDoesNotExist()
    }

    @Test
    fun `кнопка назад зовёт onBack`() = runComposeUiTest {
        val packet = samplePacket()
        var back = false

        setContent { PacketDiffScreen(packet = packet, onBack = { back = true }) }

        onNodeWithTag("packet-diff-back").performClick()

        assertTrue(back, "кнопка назад обязана звать onBack")
    }

    @Test
    fun `если пакет исчез из сессии возвращаемся в инбокс`() = runBlocking {
        withTimeout(3000) {
            runComposeUiTest {
                var recomposeTrigger by mutableStateOf(0)
                var missingCalls = 0

                setContent {
                    // Состояние должно реально читаться в UI, иначе Compose оптимизирует bare expression
                    // и рекомпозиции не происходят. onMissing НЕ должен менять это состояние,
                    // иначе при вызове в теле composable возникнет бесконечная рекомпозиция.
                    Text("trigger: $recomposeTrigger")
                    PacketDiffDestination(
                        packetId = PacketId("gone"),
                        packets = emptyList(),
                        onBack = {},
                        onMissing = { missingCalls++ },
                    )
                }

                waitForIdle()
                recomposeTrigger = 1
                waitForIdle()
                recomposeTrigger = 2
                waitForIdle()

                // onMissing должен сработать ровно один раз (при первой композиции) через side-effect,
                // а не при каждой рекомпозиции, вызванной изменениями recomposeTrigger.
                assertEquals(1, missingCalls, "onMissing должен быть вызван ровно один раз через side-effect")
            }
        }
    }

    private fun samplePacket(): ChangePacket = ChangePacket(
        id = PacketId("p-diff"),
        taskId = TaskId("task-diff"),
        revision = 1,
        title = "Пакет для diff",
        summary = "",
        files = listOf(
            FileChange(
                path = "src/Login.kt",
                changeKind = FileChangeKind.MODIFIED,
                hunks = listOf(
                    Hunk(
                        id = HunkId("h-1"),
                        filePath = "src/Login.kt",
                        startLine = 1,
                        kind = HunkKind.REPLACE,
                        risk = RiskLevel.NORMAL,
                        lines = listOf(
                            HunkLine(
                                kind = LineKind.CONTEXT,
                                oldNumber = 1,
                                newNumber = 1,
                                text = "context line",
                            ),
                            HunkLine(
                                kind = LineKind.REMOVED,
                                oldNumber = 2,
                                text = "removed line",
                            ),
                            HunkLine(
                                kind = LineKind.ADDED,
                                newNumber = 2,
                                text = "added line",
                            ),
                        ),
                    ),
                ),
                addedLines = 1,
                removedLines = 1,
            ),
        ),
        risk = RiskLevel.NORMAL,
        tests = TestStatus(state = TestState.NOT_RUN),
        source = ChangeSource.AGENT,
        status = PacketStatus.AWAITING_REVIEW,
        branch = "ai/task-diff",
        createdAt = Instant.fromEpochSeconds(1),
    )
}
