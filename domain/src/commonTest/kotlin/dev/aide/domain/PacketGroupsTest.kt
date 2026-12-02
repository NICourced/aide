package dev.aide.domain

import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Группировка пакетов по смыслу, источнику и статусу (T-1.27). */
class PacketGroupsTest {

    @Test
    fun `normalizeGroupLabel обрезает крайние пробелы и схлопывает внутренние`() {
        assertEquals("Авторизация", normalizeGroupLabel("  Авторизация  "))
        assertEquals("Сетевой слой", normalizeGroupLabel("Сетевой\t\n слой"))
    }

    @Test
    fun `normalizeGroupLabel отбрасывает метки длиннее 40 символов`() {
        val longLabel = "а".repeat(41)
        assertNull(normalizeGroupLabel(longLabel))
        assertEquals("а".repeat(40), normalizeGroupLabel("а".repeat(40)))
    }

    @Test
    fun `normalizeGroupLabel отбрасывает пустые и мусорные строки`() {
        assertNull(normalizeGroupLabel(""))
        assertNull(normalizeGroupLabel("   "))
        assertNull(normalizeGroupLabel("!!!"))
        assertNull(normalizeGroupLabel(null))
    }

    @Test
    fun `normalizeGroupLabel оставляет русские буквы и цифры`() {
        assertEquals("Тесты 2", normalizeGroupLabel("Тесты 2"))
    }

    @Test
    fun `groupPackets SEMANTIC использует override вместо метки агента`() {
        val packets = listOf(
            packet(taskId = "t-1", semanticGroup = "Авторизация"),
            packet(taskId = "t-2", semanticGroup = "Сеть"),
        )
        val overrides = mapOf("t-1" to "Рефакторинг")

        val groups = groupPackets(packets, overrides, GroupingMode.SEMANTIC)

        assertEquals(listOf("Рефакторинг", "Сеть"), groupNames(groups))
        assertEquals(listOf("t-2"), groups.first { it.name == "Сеть" }.packets.map { it.taskId.value })
        assertEquals(listOf("t-1"), groups.first { it.name == "Рефакторинг" }.packets.map { it.taskId.value })
    }

    @Test
    fun `groupPackets SEMANTIC без override и метки кладёт пакет в Прочее`() {
        val packets = listOf(packet(taskId = "t-1", semanticGroup = null))

        val groups = groupPackets(packets, emptyMap(), GroupingMode.SEMANTIC)

        assertEquals(listOf("Прочее"), groupNames(groups))
    }

    @Test
    fun `groupPackets SEMANTIC ставит Прочее последней`() {
        val packets = listOf(
            packet(taskId = "t-1", semanticGroup = null),
            packet(taskId = "t-2", semanticGroup = "Авторизация"),
            packet(taskId = "t-3", semanticGroup = "Тесты"),
        )

        val groups = groupPackets(packets, emptyMap(), GroupingMode.SEMANTIC)

        assertEquals(listOf("Авторизация", "Тесты", "Прочее"), groupNames(groups))
    }

    @Test
    fun `groupPackets SOURCE группирует по имени источника`() {
        val packets = listOf(
            packet(taskId = "t-1", source = ChangeSource.AGENT, semanticGroup = "А"),
            packet(taskId = "t-2", source = ChangeSource.HUMAN, semanticGroup = "А"),
        )

        val groups = groupPackets(packets, mapOf("t-1" to "Игнорировать"), GroupingMode.SOURCE)

        assertEquals(listOf("AGENT", "HUMAN"), groupNames(groups))
    }

    @Test
    fun `groupPackets STATUS группирует по статусу`() {
        val packets = listOf(
            packet(taskId = "t-1", status = PacketStatus.AWAITING_REVIEW),
            packet(taskId = "t-2", status = PacketStatus.ACCEPTED),
        )

        val groups = groupPackets(packets, emptyMap(), GroupingMode.STATUS)

        assertEquals(listOf("ACCEPTED", "AWAITING_REVIEW"), groupNames(groups))
    }

    @Test
    fun `groupPackets сохраняет порядок пакетов внутри группы`() {
        val packets = listOf(
            packet(taskId = "t-1", semanticGroup = "А"),
            packet(taskId = "t-2", semanticGroup = "А"),
            packet(taskId = "t-3", semanticGroup = "А"),
        )

        val group = groupPackets(packets, emptyMap(), GroupingMode.SEMANTIC).single()

        assertEquals(listOf("t-1", "t-2", "t-3"), group.packets.map { it.taskId.value })
    }

    @Test
    fun `groupPackets пустой вход даёт пустой список`() {
        assertEquals(emptyList(), groupPackets(emptyList(), emptyMap(), GroupingMode.SEMANTIC))
    }

    @Test
    fun `groupPackets детерминирован при равных ключах`() {
        val packets = listOf(
            packet(taskId = "t-1", semanticGroup = "B"),
            packet(taskId = "t-2", semanticGroup = "A"),
            packet(taskId = "t-3", semanticGroup = "B"),
            packet(taskId = "t-4", semanticGroup = null),
        )

        val groups = groupPackets(packets, emptyMap(), GroupingMode.SEMANTIC)

        assertEquals(listOf("A", "B", "Прочее"), groupNames(groups))
        assertEquals(listOf("t-2"), groups[0].packets.map { it.taskId.value })
        assertEquals(listOf("t-1", "t-3"), groups[1].packets.map { it.taskId.value })
        assertEquals(listOf("t-4"), groups[2].packets.map { it.taskId.value })
    }

    private fun groupNames(groups: List<PacketGroup>): List<String> = groups.map { it.name }

    private fun packet(
        taskId: String,
        semanticGroup: String? = null,
        source: ChangeSource = ChangeSource.AGENT,
        status: PacketStatus = PacketStatus.AWAITING_REVIEW,
    ): ChangePacket = ChangePacket(
        id = PacketId("p-$taskId"),
        taskId = TaskId(taskId),
        revision = 1,
        title = "title",
        summary = "summary",
        files = emptyList(),
        risk = RiskLevel.NORMAL,
        tests = TestStatus(state = TestState.NOT_RUN),
        source = source,
        status = status,
        branch = "ai/$taskId",
        semanticGroup = semanticGroup,
        createdAt = Instant.fromEpochMilliseconds(1_758_535_200_000),
    )
}
