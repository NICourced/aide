package dev.aide.host.agent

import dev.aide.agent.llm.LlmClient
import dev.aide.agent.llm.LlmRequest
import dev.aide.agent.llm.LlmResponse
import dev.aide.agent.llm.LlmToolCall
import dev.aide.agent.ports.ChangePackets
import dev.aide.client.state.HostClient
import dev.aide.domain.AgentRun
import dev.aide.domain.AutonomyMode
import dev.aide.domain.ChangePacket
import dev.aide.domain.ChangeSource
import dev.aide.domain.Cost
import dev.aide.domain.PacketId
import dev.aide.domain.PacketStatus
import dev.aide.domain.PlanStep
import dev.aide.domain.RunId
import dev.aide.domain.RunState
import dev.aide.domain.StepStatus
import dev.aide.domain.TaskId
import dev.aide.domain.TestState
import dev.aide.host.EmbeddedHost
import dev.aide.host.git.GitCliFixture
import dev.aide.protocol.DiffContextSource
import dev.aide.protocol.WorkspaceId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock

/** Сквозные проверки пакетов изменений: сборка при завершении прогона и ревизии (T-1.24). */
class AgentRunPacketProtocolTest : AgentRunProtocolTestBase() {

    @Test
    fun `по завершении прогона собирается пакет изменений и доходит до клиента`() = runBlocking {
        val database = tempDatabase()
        allowWrite(database)
        val host = EmbeddedHost.open(
            databasePath = database,
            models = scripted(WriteOnceModel()),
            planner = fixedPlanner(1),
        )
        try {
            val (connection, client) = newClient(host, "packet")
            client.start()
            awaitConnected(connection)
            openRepository(client)

            val taskId = client.postTaskApprovingPlan("Поправь файл", AutonomyMode.ASK_BEFORE_CHANGES)
                .getOrThrow()
            val taskBranch = "ai/${taskId.value}"

            val finished = awaitRun(client) { it.state == RunState.FINISHED }
            assertNotNull(finished, "прогон обязан завершиться: ${client.session.value.runs}")

            val packet = withTimeoutOrNull(10_000) {
                while (client.session.value.packets.none { it.taskId == taskId }) delay(20)
                client.session.value.packets.first { it.taskId == taskId }
            }
            assertNotNull(packet, "пакет обязан прийти событием или снимком: ${client.session.value.packets}")
            assertEquals(taskBranch, packet.branch)
            assertEquals(PacketStatus.AWAITING_REVIEW, packet.status)
            assertEquals(ChangeSource.AGENT, packet.source)
            assertTrue(packet.files.isNotEmpty(), "пакет содержит изменения из ветки задачи")
            assertTrue(
                packet.files.any { it.path == FILE },
                "пакет содержит правку файла: ${packet.files.map { it.path }}",
            )
            assertTrue(packet.baseCommit?.isNotEmpty() == true)
            assertTrue(packet.headCommit?.isNotEmpty() == true)
            assertEquals(TestState.NOT_RUN, packet.tests.state)

            // Пакет сохранён в базе: перезапрос состояния после реконнекта его вернёт.
            client.agentStatus().getOrThrow()
            assertTrue(
                client.session.value.packets.any { it.id == packet.id && it.revision == packet.revision },
                "сохранённый пакет возвращается в снимке агента",
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `вторая доработка создаёт revision 2 и не портит контекст revision 1`() = runBlocking {
        val database = tempDatabase()
        allowWrite(database)
        val host = EmbeddedHost.open(
            databasePath = database,
            models = scripted(WriteOnceModel(PACKET_FILE, PACKET_V1)),
            planner = fixedPlanner(1),
        )
        try {
            val (connection, client) = newClient(host, "packet-revisions")
            client.start()
            awaitConnected(connection)

            // Базовый файл, который обе доработки будут менять.
            repo.root.resolve(PACKET_FILE).writeText(PACKET_BASE)
            GitCliFixture.run(listOf("git", "add", PACKET_FILE), repo.root)
            GitCliFixture.run(listOf("git", "commit", "-m", "base"), repo.root)
            openRepository(client)

            val taskId = client.postTaskApprovingPlan("Поправь файл", AutonomyMode.ASK_BEFORE_CHANGES)
                .getOrThrow()
            val taskBranch = "ai/${taskId.value}"

            val finished = awaitRun(client) { it.state == RunState.FINISHED }
            assertNotNull(finished, "прогон обязан завершиться: ${client.session.value.runs}")

            val packet1 = withTimeoutOrNull(10_000) {
                while (client.session.value.packets.none { it.taskId == taskId }) delay(20)
                client.session.value.packets.first { it.taskId == taskId }
            }
            assertNotNull(packet1, "revision 1 обязана прийти: ${client.session.value.packets}")
            assertEquals(1, packet1.revision)

            // Дожидаемся, пока хост вернёт дерево на master: ручная доработка идёт в ветке задачи,
            // а одновременные git-операции хоста могут конфликтовать с checkout.
            assertEquals("master", awaitBranch(client, "master"), "дерево вернулось на базовую ветку")

            // Ручная доработка в ветке задачи: ещё один коммит, хост не знает о нём заранее.
            commitPacketV2(taskBranch)

            val packet2 = publishSecondRevision(host, client, taskId)
            assertRevision2(packet1, packet2)

            val workspaceId = client.session.value.hostState?.workspaceId
            assertNotNull(workspaceId, "воркспейс открыт")
            assertRevisionContexts(client, workspaceId, packet1, packet2)
        } finally {
            host.close()
        }
    }

    private suspend fun publishSecondRevision(
        host: EmbeddedHost,
        client: HostClient,
        taskId: TaskId,
    ): ChangePacket {
        // Собираем revision 2 напрямую через порт: в MVP нет команды «переделать задачу»,
        // но пакетная ревизия создаётся именно этим вызовом.
        val task = client.session.value.tasks.first { it.id == taskId }
        val run2 = AgentRun(
            id = RunId("r-2"),
            taskId = taskId,
            state = RunState.FINISHED,
            mode = AutonomyMode.ASK_BEFORE_CHANGES,
            plan = listOf(PlanStep(index = 0, summary = "доработка", status = StepStatus.DONE)),
            startedAt = Clock.System.now(),
            finishedAt = Clock.System.now(),
            elapsedMillis = 1000,
            cost = Cost(),
        )
        val store = host.graph.koin.get<dev.aide.host.store.HostStore>()
        store.runs.save(run2)
        return host.graph.koin.get<ChangePackets>().publish(task, run2)
    }

    private fun commitPacketV2(taskBranch: String) {
        GitCliFixture.run(listOf("git", "checkout", taskBranch), repo.root)
        repo.root.resolve(PACKET_FILE).writeText(PACKET_V2)
        GitCliFixture.run(listOf("git", "add", PACKET_FILE), repo.root)
        GitCliFixture.run(listOf("git", "commit", "-m", "вторая доработка"), repo.root)
        GitCliFixture.run(listOf("git", "checkout", "master"), repo.root)
    }

    private fun assertRevision2(
        packet1: ChangePacket,
        packet2: ChangePacket,
    ) {
        assertEquals(2, packet2.revision)
        assertEquals(packet1.id, packet2.id)
        assertEquals(packet1.baseCommit, packet2.baseCommit, "baseCommit общий")
        assertTrue(packet2.headCommit != packet1.headCommit, "headCommit второй доработки отличается")
    }

    private suspend fun assertRevisionContexts(
        client: HostClient,
        workspaceId: WorkspaceId,
        packet1: ChangePacket,
        packet2: ChangePacket,
    ) {
        assertContextEquals(
            client, workspaceId, PACKET_FILE, DiffContextSource.PACKET_OLD,
            packet1.id, 1, listOf(PACKET_BASE.trim()),
            "PACKET_OLD revision 1 — базовое содержимое",
        )
        assertContextEquals(
            client, workspaceId, PACKET_FILE, DiffContextSource.PACKET_NEW,
            packet1.id, 1, listOf(PACKET_V1.trim()),
            "PACKET_NEW revision 1 — первая доработка",
        )
        assertContextEquals(
            client, workspaceId, PACKET_FILE, DiffContextSource.PACKET_OLD,
            packet2.id, 2, listOf(PACKET_BASE.trim()),
            "PACKET_OLD revision 2 — базовое содержимое",
        )
        assertContextEquals(
            client, workspaceId, PACKET_FILE, DiffContextSource.PACKET_NEW,
            packet2.id, 2, listOf(PACKET_V2.trim()),
            "PACKET_NEW revision 2 — вторая доработка",
        )
    }

    @Suppress("LongParameterList")
    private suspend fun assertContextEquals(
        client: HostClient,
        workspaceId: WorkspaceId,
        path: String,
        source: DiffContextSource,
        packetId: PacketId,
        packetRevision: Int,
        expected: List<String>,
        message: String,
    ) {
        assertEquals(
            expected,
            client.diffContext.context(
                workspaceId = workspaceId,
                path = path,
                startLine = 1,
                lineCount = 10,
                source = source,
                packetId = packetId,
                packetRevision = packetRevision,
            ).getOrThrow().lines.map { it.text },
            message,
        )
    }
}

/** Модель, один раз просящая запись файла, а затем завершающая шаг. */
private class WriteOnceModel(
    private val path: String = FILE,
    private val content: String = WRITTEN,
) : LlmClient {
    private val calls = AtomicInteger(0)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val index = calls.incrementAndGet()
        return if (index == 1) {
            LlmResponse.Text(
                text = "",
                cost = Cost(),
                elapsedMillis = 1,
                toolCalls = listOf(
                    LlmToolCall(
                        id = "write-1",
                        name = WRITE_FILE,
                        arguments = """{"path":"$path","content":"$content"}""",
                    ),
                ),
            )
        } else {
            LlmResponse.Text(text = "готово", cost = Cost(), elapsedMillis = 1)
        }
    }
}

/** Файл для сквозной проверки пакетных ревизий. */
private const val PACKET_FILE: String = "data.txt"

/** Содержимое файла в базовом коммите. */
private const val PACKET_BASE: String = "base\n"

/** Содержимое файла после первой доработки. */
private const val PACKET_V1: String = "version1\n"

/** Содержимое файла после второй доработки. */
private const val PACKET_V2: String = "version2\n"
