package dev.aide.domain

import dev.aide.domain.risk.RiskEvaluator
import kotlinx.datetime.Instant
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Round-trip: сериализация и обратный разбор дают равный объект (T-0.5).
 * Формат — CBOR, тот же, что поедет по сети в задаче 8.
 * CBOR в kotlinx.serialization помечен экспериментальным — отсюда opt-in.
 */
@OptIn(ExperimentalSerializationApi::class)
class DomainRoundTripTest {

    private val cbor = Cbor { ignoreUnknownKeys = true }
    private inline fun <reified T> roundTrip(value: T): T =
        cbor.decodeFromByteArray(cbor.encodeToByteArray(value))

    @Test
    fun `RiskLevel переживает round-trip`() {
        assertEquals(RiskLevel.RISKY, roundTrip(RiskLevel.RISKY))
    }

    @Test
    fun `AutonomyMode переживает round-trip`() {
        assertEquals(AutonomyMode.FULL_AUTO_WITH_CHECKPOINTS, roundTrip(AutonomyMode.FULL_AUTO_WITH_CHECKPOINTS))
    }

    @Test
    fun `решение по плану переживает round-trip обоими вариантами`() {
        // Оба варианта — через тип интерфейса: по проводу едет именно он, и без
        // дискриминатора «переделать» разбиралось бы как «подтвердить» (T-1.2).
        assertEquals(PlanDecision.Approve, roundTrip<PlanDecision>(PlanDecision.Approve))
        assertEquals(PlanDecision.Replan("уточни шаги"), roundTrip<PlanDecision>(PlanDecision.Replan("уточни шаги")))
    }

    @Test
    fun `ToolPermission переживает round-trip`() {
        assertEquals(DomainFixtures.toolPermission, roundTrip(DomainFixtures.toolPermission))
    }

    @Test
    fun `Task переживает round-trip`() {
        assertEquals(DomainFixtures.task, roundTrip(DomainFixtures.task))
    }

    @Test
    fun `AgentRun переживает round-trip`() {
        assertEquals(DomainFixtures.run, roundTrip(DomainFixtures.run))
    }

    @Test
    fun `AgentRun с пустыми списками и null-полями переживает round-trip`() {
        val decoded = roundTrip(DomainFixtures.emptyRun)
        assertEquals(DomainFixtures.emptyRun, decoded)
        assertTrue(decoded.plan.isEmpty())
        assertNull(decoded.finishedAt)
        assertEquals(false, decoded.cost.known)
    }

    @Test
    fun `ToolCall переживает round-trip`() {
        assertEquals(DomainFixtures.toolCall, roundTrip(DomainFixtures.toolCall))
    }

    @Test
    fun `Hunk переживает round-trip`() {
        assertEquals(DomainFixtures.hunk, roundTrip(DomainFixtures.hunk))
    }

    @Test
    fun `Hunk с explanation переживает round-trip`() {
        val explained = DomainFixtures.hunk.copy(
            explanation = HunkExplanation(
                what = "Заменил заглушку на вызов сервиса",
                why = "Чтобы токен выдавался реальным сервисом",
            ),
        )
        assertEquals(explained, roundTrip(explained))
    }

    @Test
    fun `HunkExplanation с рисками и связями переживает round-trip`() {
        val explained = DomainFixtures.hunk.copy(
            explanation = HunkExplanation(
                what = "Добавил поле",
                why = "Для нового API",
                risks = listOf(HunkRisk.PUBLIC_API, HunkRisk.DEFAULT_BEHAVIOR),
                relatedFiles = listOf("src/a/Client.kt", "src/b/Service.kt"),
            ),
        )
        assertEquals(explained, roundTrip(explained))
    }

    @Test
    fun `HunkExplanation без новых полей декодируется с пустыми списками`() {
        val raw = RawHunkExplanation(
            what = "Старый ответ",
            why = "Без рисков и связей",
        )
        val bytes = cbor.encodeToByteArray(raw)
        val decoded = cbor.decodeFromByteArray<HunkExplanation>(bytes)
        assertEquals(emptyList<HunkRisk>(), decoded.risks)
        assertEquals(emptyList<String>(), decoded.relatedFiles)
    }

    @Test
    fun `Hunk без explanation читается из старой записи как null`() {
        val bytes = cbor.encodeToByteArray(DomainFixtures.hunk.copy(explanation = null))
        val decoded = cbor.decodeFromByteArray<Hunk>(bytes)
        assertNull(decoded.explanation)
    }

    @Test
    fun `Hunk без поля explanation вовсе декодируется в null`() {
        val raw = RawHunk(
            id = DomainFixtures.hunk.id,
            filePath = DomainFixtures.hunk.filePath,
            startLine = DomainFixtures.hunk.startLine,
            kind = DomainFixtures.hunk.kind,
            risk = DomainFixtures.hunk.risk,
            lines = DomainFixtures.hunk.lines,
        )
        val bytes = cbor.encodeToByteArray(raw)
        val decoded = cbor.decodeFromByteArray<Hunk>(bytes)
        assertNull(decoded.explanation)
    }

    @Test
    fun `FileChange переживает round-trip и сохраняет previousPath`() {
        val decoded = roundTrip(DomainFixtures.fileChangeRenamed)
        assertEquals("src/auth/Login.kt", decoded.previousPath)
        assertEquals(DomainFixtures.fileChangeRenamed, decoded)
    }

    @Test
    fun `ChangePacket с вложенными hunk-ами переживает round-trip`() {
        val decoded = roundTrip(DomainFixtures.packet)
        assertEquals(DomainFixtures.packet, decoded)
        assertEquals(2, decoded.files.size)
        assertEquals(DomainFixtures.hunk, decoded.files.first().hunks.first())
    }

    @Test
    fun `ChangePacket с семантической группой переживает round-trip`() {
        val packet = DomainFixtures.packet.copy(semanticGroup = "Авторизация")
        val decoded = roundTrip(packet)
        assertEquals(packet, decoded)
        assertEquals("Авторизация", decoded.semanticGroup)
    }

    @Test
    fun `ChangePacket без поля semanticGroup декодируется с null`() {
        val bytes = cbor.encodeToByteArray(
            rawPacket(risk = DomainFixtures.packet.risk, files = DomainFixtures.packet.files),
        )
        val decoded = cbor.decodeFromByteArray<ChangePacket>(bytes)
        assertNull(decoded.semanticGroup)
    }

    @Test
    fun `ChangePacket без файлов переживает round-trip`() {
        val decoded = roundTrip(DomainFixtures.emptyPacket)
        assertTrue(decoded.files.isEmpty())
        assertEquals(TestState.NOT_RUN, decoded.tests.state)
        assertNull(decoded.snapshotRef)
    }

    @Test
    fun `ReviewDecision на уровне блока переживает round-trip`() {
        assertEquals(DomainFixtures.decision, roundTrip(DomainFixtures.decision))
    }

    @Test
    fun `ReviewDecision на уровне пакета переживает round-trip и сохраняет null`() {
        val decoded = roundTrip(DomainFixtures.packetLevelDecision)
        assertEquals(DomainFixtures.packetLevelDecision, decoded)
        assertNull(decoded.targetHunkId)
        assertNull(decoded.comment)
    }

    @Test
    fun `Snapshot переживает round-trip`() {
        assertEquals(DomainFixtures.snapshot, roundTrip(DomainFixtures.snapshot))
    }

    @Test
    fun `SnapshotPreview переживает round-trip с полным хешем HEAD`() {
        val preview = SnapshotPreview(
            snapshot = DomainFixtures.snapshot,
            headCommit = "0f1e2d3c4b5a69788796a5b4c3d2e1f009182736",
            files = listOf(
                SnapshotFileChange(
                    path = "src/Main.kt",
                    changeKind = FileChangeKind.MODIFIED,
                    addedLines = 3,
                    removedLines = 1,
                ),
                SnapshotFileChange(
                    path = "src/Moved.kt",
                    previousPath = "src/Old.kt",
                    changeKind = FileChangeKind.RENAMED,
                    addedLines = 0,
                    removedLines = 0,
                ),
            ),
        )
        assertEquals(preview, roundTrip(preview))
    }

    @Test
    fun `SnapshotFileChange сохраняет previousPath и нули`() {
        val change = SnapshotFileChange(
            path = "src/New.kt",
            changeKind = FileChangeKind.ADDED,
            addedLines = 0,
            removedLines = 0,
        )
        val decoded = roundTrip(change)
        assertEquals(change, decoded)
        assertNull(decoded.previousPath)
    }

    @Test
    fun `AgentRun помнит модель, на которой шёл прогон`() {
        val decoded = roundTrip(DomainFixtures.run)

        assertEquals("openai/gpt-4o", decoded.modelAlias, "алиас модели обязан переживать round-trip")
    }

    @Test
    fun `ChangeProposal переживает round-trip`() {
        assertEquals(DomainFixtures.changeProposal, roundTrip(DomainFixtures.changeProposal))
    }

    @Test
    fun `ToolOutcome PROPOSED переживает round-trip`() {
        assertEquals(ToolOutcome.PROPOSED, roundTrip(ToolOutcome.PROPOSED))
    }

    @Test
    fun `AgentRun помнит свои снапшоты`() {
        // По этому списку хост отличает снапшоты незакрытой задачи от вытесняемых,
        // поэтому он обязан доехать до базы и обратно, а не потеряться в сериализации.
        val decoded = roundTrip(DomainFixtures.run)

        assertEquals(
            listOf(SnapshotRef("refs/ai/snap/1758535200000-before-agent-step")),
            decoded.snapshots,
        )
        assertTrue(roundTrip(DomainFixtures.emptyRun).snapshots.isEmpty(), "без снапшотов список пустой")
    }

    @Test
    fun `AgentRun помнит порог объёма`() {
        assertEquals(75, roundTrip(DomainFixtures.run).safeVolumeThresholdLines)
        assertEquals(50, roundTrip(DomainFixtures.emptyRun).safeVolumeThresholdLines)
    }

    @Test
    fun `Task помнит порог объёма`() {
        assertEquals(75, roundTrip(DomainFixtures.task).requestedSafeVolumeThresholdLines)
    }

    @Test
    fun `старые Task и AgentRun без порога читаются со значением по умолчанию`() {
        val oldTask = DomainFixtures.task.copy(requestedSafeVolumeThresholdLines = null)
        val oldRun = DomainFixtures.run.copy(safeVolumeThresholdLines = 50)

        assertEquals(50, RiskEvaluator.sanitizeVolumeThreshold(roundTrip(oldTask).requestedSafeVolumeThresholdLines))
        assertEquals(50, roundTrip(oldRun).safeVolumeThresholdLines)
    }

    @Test
    fun `AgentRun без записанной модели переживает round-trip`() {
        // Поле аддитивное: прогоны, начатые до настройки моделей, читаются с пустым алиасом.
        assertEquals("", DomainFixtures.emptyRun.modelAlias)
        assertEquals("", roundTrip(DomainFixtures.emptyRun).modelAlias)
    }

    @Test
    fun `AgentConfig переживает round-trip`() {
        val decoded = roundTrip(DomainFixtures.agentConfig)

        assertEquals(DomainFixtures.agentConfig, decoded)
        assertEquals(2, decoded.providers.size)
        assertEquals(2, decoded.models.size)
        assertNull(decoded.providers.last().apiKeyEnv, "локальному провайдеру ключ не нужен")
        assertNull(decoded.models.last().pricePerMillionOutMicros, "без ставки цена неизвестна, а не ноль")
    }

    @Test
    fun `пустая конфигурация моделей переживает round-trip`() {
        val decoded = roundTrip(AgentConfig())

        assertEquals(AgentConfig(), decoded)
        assertTrue(decoded.providers.isEmpty())
        assertTrue(decoded.models.isEmpty())
        assertNull(decoded.defaultModel)
    }

    @Test
    fun `заготовка каталога переживает round-trip`() {
        assertEquals(DomainFixtures.catalogEntry, roundTrip(DomainFixtures.catalogEntry))
    }

    @Test
    fun `отказ проверки модели с именем переменной переживает round-trip`() {
        // Имя переменной — единственное, что объясняет пользователю, что ему задать,
        // поэтому оно обязано доехать до клиента, а не потеряться в коде ошибки.
        val decoded = roundTrip<ModelCheckFailure>(ModelCheckFailure.MissingKey("DEEPSEEK_API_KEY"))

        assertEquals(ModelCheckFailure.MissingKey("DEEPSEEK_API_KEY"), decoded)
    }

    @Test
    fun `коды отказа проверки модели замкнуты и не зависят от текста`() {
        assertEquals("missing_key", ModelCheckFailure.MissingKey("K").code)
        assertEquals("unsupported", ModelCheckFailure.Unsupported.code)
        assertEquals("NOT_CONFIGURED", ModelCheckFailure.NotConfigured.code)
        assertEquals("NOT_CONFIGURED", ModelCheckFailure.UnknownModel("нет-такого").code)
    }

    @Test
    fun `производные счётчики строк считаются по файлам`() {
        assertEquals(2, DomainFixtures.packet.addedLines)
        assertEquals(2, DomainFixtures.packet.removedLines)
    }

    /**
     * Двойник [Hunk] без поля `explanation`: проверяет, что запись, созданная до
     * появления этого поля, декодируется с `null`, а не падает.
     */
    @Serializable
    private data class RawHunk(
        val id: HunkId,
        val filePath: String,
        val startLine: Int,
        val kind: HunkKind,
        val risk: RiskLevel,
        val lines: List<HunkLine>,
    )

    /**
     * Двойник [HunkExplanation] без полей `risks` и `relatedFiles`: запись T-1.25
     * должна декодироваться с пустыми списками, а не падать.
     */
    @Serializable
    private data class RawHunkExplanation(
        val what: String,
        val why: String,
    )

    /**
     * Двойник [ChangePacket] без `init`-валидации: только через него можно собрать байты,
     * которые конструктор пакета отверг бы. Имена и типы полей совпадают с настоящим
     * пакетом, поэтому [Cbor] разбирает эти байты как [ChangePacket].
     */
    @Serializable
    private data class RawChangePacket(
        val id: PacketId,
        val taskId: TaskId,
        val revision: Int,
        val title: String,
        val summary: String,
        val files: List<FileChange>,
        val risk: RiskLevel,
        val tests: TestStatus,
        val source: ChangeSource,
        val status: PacketStatus,
        val branch: String,
        val snapshotRef: SnapshotRef? = null,
        val createdAt: Instant,
    )

    private fun rawPacket(risk: RiskLevel, files: List<FileChange>): RawChangePacket {
        val packet = DomainFixtures.packet
        return RawChangePacket(
            id = packet.id,
            taskId = packet.taskId,
            revision = packet.revision,
            title = packet.title,
            summary = packet.summary,
            files = files,
            risk = risk,
            tests = packet.tests,
            source = packet.source,
            status = packet.status,
            branch = packet.branch,
            snapshotRef = packet.snapshotRef,
            createdAt = packet.createdAt,
        )
    }

    @Test
    fun `разбор CBOR с риском ниже максимума по hunk-ам отвергается`() {
        val riskyHunk = DomainFixtures.hunk.copy(risk = RiskLevel.RISKY)
        val bytes = cbor.encodeToByteArray(
            rawPacket(risk = RiskLevel.SAFE, files = listOf(DomainFixtures.fileChange.copy(hunks = listOf(riskyHunk)))),
        )

        // Согласованный вход разбирается в объект…
        assertEquals(RiskLevel.RISKY, roundTrip(DomainFixtures.packet.copy(risk = RiskLevel.RISKY)).risk)

        // …а несовместимый с инвариантом 5 — нет: валидация живёт в конструкторе,
        // и десериализатор вызывает именно его, поэтому обойти инвариант готовым CBOR нельзя.
        val violation = assertFailsWith<DomainViolation> { cbor.decodeFromByteArray<ChangePacket>(bytes) }
        assertEquals(DomainInvariant.PACKET_RISK_NOT_BELOW_HUNKS, violation.invariant)
    }

    @Test
    fun `обрезанный CBOR падает на разборе, не доходя до валидации`() {
        // Тест из плана подаёт `{"risk":"SAFE"}` — это не CBOR пакета, поэтому разбор
        // отвергает вход раньше, чем дело дойдёт до `init`-блока и инварианта 5.
        // Ценность теста в другом: неполный вход не превращается в объект.
        assertFailsWith<SerializationException> {
            cbor.decodeFromByteArray<ChangePacket>("""{"risk":"SAFE"}""".toByteArray())
        }
    }
}
